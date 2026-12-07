# quickstart V4..V9 端到端验收脚本（下单结算 / 超时仲裁 / 评价积分 / 换师退费 / 全量导出 / 一键求助）
# 前置：Compose 五容器 healthy；platform-bootstrap 已启动且 MQ_ENABLED=true
# 用法：powershell -File e2e-v4-v9.ps1
param(
    [string]$Api = "http://127.0.0.1:8080",
    [string]$EscrowSecret = "dianshi-escrow-dev-secret-0123456789abcdef"
)

$ErrorActionPreference = "Stop"
$script:pass = 0
$script:fail = 0

function Check($name, $condition, $detail) {
    if ($condition) { $script:pass++; Write-Host ("[PASS] {0}" -f $name) }
    else { $script:fail++; Write-Host ("[FAIL] {0} :: {1}" -f $name, $detail) }
}
function Json($obj) { , [System.Text.Encoding]::UTF8.GetBytes((ConvertTo-Json -InputObject $obj -Depth 10)) }
function InvokeJson($method, $uri, $headers, $bodyObj) {
    Invoke-RestMethod -Method $method -Uri $uri -Headers $headers `
        -ContentType "application/json; charset=utf-8" -Body ([byte[]] (Json $bodyObj))
}
function Token($username, $role) {
    $r = InvokeJson "Post" "$Api/v1/auth/token" @{} @{ username = $username; role = $role }
    @{ auth = @{ Authorization = "Bearer " + $r.token } }
}
function RunSql($database, $sql) {
    $prev = $ErrorActionPreference; $ErrorActionPreference = "Continue"
    $out = python "$PSScriptRoot/mysql-query.py" $database $sql 2>&1
    $ErrorActionPreference = $prev
    $text = ($out | ForEach-Object { "$_" }) -join "`n"
    if ($text -match "Traceback") { throw "MySQL 执行失败: $text" }
    return @($out | ForEach-Object { "$_" })
}
function MysqlQuery($sql) { RunSql "ds_domain" $sql }
function MysqlSettle($sql) { RunSql "ds_settlement" $sql }
function SqlScalar($database, $sql) {
    $rows = @(RunSql $database $sql)
    if ($rows.Count -eq 0) { return "" }
    return "$($rows[0])"
}
# PowerShell 5 对无 charset 的 JSON 响应按 Latin-1 解码：按原样字节还原 UTF-8 文本
function DecodeUtf8($text) {
    if (-not $text) { return $text }
    return [System.Text.Encoding]::UTF8.GetString([System.Text.Encoding]::GetEncoding(28591).GetBytes($text))
}

function EscrowCallback($bodyString) {
    $t = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $nonce = [guid]::NewGuid().ToString("N")
    $hmac = New-Object System.Security.Cryptography.HMACSHA256
    $hmac.Key = [System.Text.Encoding]::UTF8.GetBytes($EscrowSecret)
    $msgBytes = [System.Text.Encoding]::UTF8.GetBytes("$t.$nonce.$bodyString")
    $hex = ([System.BitConverter]::ToString($hmac.ComputeHash($msgBytes)) -replace "-", "").ToLower()
    $sig = "t=$t,n=$nonce,v1=$hex"
    Invoke-RestMethod -Method Post -Uri "$Api/internal/escrow/deposit-callback" `
        -Headers @{ "X-Escrow-Signature" = $sig } -ContentType "application/json" -Body $bodyString
}

function NewDemand($guardian, $tag) {
    $body = InvokeJson "Post" "$Api/v1/demands" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
        studentNo = "ST-$tag"; gradeBand = "PRIMARY"
        weakSubjects = @("ART"); personalityTags = @("耐心")
        learningGoal = "兴趣培养"; budgetMin = 8000; budgetMax = 30000
        timeSlots = @(@{ dayOfWeek = 3; startTime = "18:00"; endTime = "20:00" })
        mode = "OFFLINE"; locationHint = "39.9042,116.4074"
        guardianConsent = @{ confirmed = $true; policyVersion = "v1.0"; channel = "APP" }
    }
    return $body.data.demandNo
}

function NewOrder($guardian, $teacherNo, $price, $lessons, $tag) {
    $demandNo = NewDemand $guardian "ST-$tag"
    $order = InvokeJson "Post" "$Api/v1/orders" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
        demandNo = $demandNo; teacherNo = $teacherNo; packageLessons = $lessons; expectedUnitPrice = $price
    }
    $orderNo = $order.data.orderNo
    $total = $order.data.totalAmount
    $body = '{"escrowTxnNo":"ESC-' + $tag + '","orderNo":"' + $orderNo + '","eventType":"DEPOSIT","status":"SUCCESS","amountCents":' + $total + ',"currency":"CNY","occurredAt":"' + (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ") + '"}'
    EscrowCallback $body | Out-Null
    $lessonNos = @()
    for ($i = 0; $i -lt 40; $i++) {
        Start-Sleep -Milliseconds 500
        $detail = (Invoke-RestMethod -Uri "$Api/v1/orders/$orderNo" -Headers $guardian.auth).data
        if ($detail.status -eq "IN_ESCROW" -and $detail.lessons.Count -eq $lessons) {
            $lessonNos = @($detail.lessons | ForEach-Object { $_.lessonNo })
            break
        }
    }
    if ($lessonNos.Count -ne $lessons) { throw "订单 $orderNo 排课未生成（期望 $lessons 节）" }
    return [pscustomobject]@{ orderNo = $orderNo; total = $total; lessonNos = $lessonNos }
}

$stamp = Get-Date -Format "yyyyMMddHHmmss"
Write-Host "=== V4..V9 端到端回归 ==="
$unitPrice = 20000

# ---------- 通用准备：教师 / 家长 ----------
$ops = Token "e2e-ops46-$stamp" "OPS"
$t1 = Token "e2e-t46-$stamp" "TEACHER"
$app1 = InvokeJson "Post" "$Api/v1/teacher/applications" ($t1.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    realNameRef = "PR-V46-$stamp-1"
    certificates = @(@{ type = "TEACHER_QUALIFICATION"; certNo = "CQ-V46-1"; issuedAt = "2020-07-01"; expireAt = "2030-07-01" })
    education = "本科·美术"; teachYears = 6
}
$teacherNo = (Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $t1.auth).data.teacherNo
MysqlQuery "UPDATE teacher SET subject_codes=JSON_ARRAY('ART'), grade_band='PRIMARY', price_per_lesson=$unitPrice, availability=JSON_ARRAY(JSON_OBJECT('dayOfWeek',3,'startTime','18:00','endTime','20:00')), base_location=ST_SRID(Point(116.4100, 39.9042), 4326), radius_m=5000 WHERE teacher_no='$teacherNo';" | Out-Null
InvokeJson "Post" "$Api/v1/ops/verify/applications/$($app1.data.applicationNo)/approve" $ops.auth @{} | Out-Null
$teacherId = [long] (SqlScalar "ds_domain" "SELECT id FROM teacher WHERE teacher_no='$teacherNo';")

# 第二位教师（仅用于确认导出文件不含他人数据）
$t2 = Token "e2e-t46b-$stamp" "TEACHER"
$app2 = InvokeJson "Post" "$Api/v1/teacher/applications" ($t2.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    realNameRef = "PR-V46-$stamp-2"
    certificates = @(@{ type = "TEACHER_QUALIFICATION"; certNo = "CQ-V46-2"; issuedAt = "2021-07-01"; expireAt = "2030-07-01" })
    education = "本科·美术"; teachYears = 2
}
$teacherNo2 = (Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $t2.auth).data.teacherNo

$guardian = Token "e2e-g46-$stamp" "GUARDIAN"

# ---------- V4 下单 -> 托管 -> 消课确认 -> 结算 ----------
$o4 = NewOrder $guardian $teacherNo $unitPrice 2 "V4-$stamp"
$o4no = $o4.orderNo; $l4 = $o4.lessonNos[0]
InvokeJson "Post" "$Api/v1/teacher/lessons/$l4/finish" ($t1.auth) @{} | Out-Null
$confirmHeaders = $guardian.auth + @{ "Idempotency-Key" = "confirm-$l4" }
$c1 = InvokeJson "Post" "$Api/v1/orders/$o4no/lessons/$l4/confirm" $confirmHeaders @{}
InvokeJson "Post" "$Api/v1/orders/$o4no/lessons/$l4/confirm" $confirmHeaders @{} | Out-Null
$lessonStatus = ""
for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Milliseconds 500
    $lessonStatus = (Invoke-RestMethod -Uri "$Api/v1/orders/$o4no" -Headers $guardian.auth).data.lessons | Where-Object { $_.lessonNo -eq $l4 } | ForEach-Object { $_.status }
    if ($lessonStatus -eq "SETTLED") { break }
}
$feeBps = 1200
$fee = [long][math]::Round($unitPrice * $feeBps / 10000.0)
$net = $unitPrice - $fee
Check "V4-1 消课确认 202 且课次最终 SETTLED" ($c1.data.lessonNo -eq $l4 -and $lessonStatus -eq "SETTLED") "status=$lessonStatus"
$settleRow = SqlScalar "ds_settlement" "SELECT CONCAT(amount, '/', party) FROM settlement_ledger WHERE lesson_no='$l4' AND entry_type='LESSON_SETTLE';"
Check "V4-2 LESSON_SETTLE 金额=单价-服务费($net)" ($settleRow -eq "$net/TEACHER") "实际 $settleRow"
$lsCount = SqlScalar "ds_settlement" "SELECT COUNT(*) FROM settlement_ledger WHERE lesson_no='$l4' AND entry_type='LESSON_SETTLE';"
$pfRow = SqlScalar "ds_settlement" "SELECT CONCAT(amount, '/', party) FROM settlement_ledger WHERE lesson_no='$l4' AND entry_type='PLATFORM_FEE';"
Check "V4-3 重复确认不产生第二条 LESSON_SETTLE" ($lsCount -eq "1") "实际 $lsCount"
Check "V4-4 PLATFORM_FEE=$fee 且 party=PLATFORM" ($pfRow -eq "$fee/PLATFORM") "实际 $pfRow"
$acct = SqlScalar "ds_settlement" "SELECT CONCAT(total_in, '/', balance) FROM escrow_account WHERE order_no='$o4no';"
Check "V4-5 托管账户累计入账/余额=$($unitPrice * 2)/$($unitPrice * 2)" ($acct -eq "$($unitPrice * 2)/$($unitPrice * 2)") "实际 $acct"
$platformAbuse = SqlScalar "ds_settlement" "SELECT COUNT(*) FROM settlement_ledger WHERE party='PLATFORM' AND entry_type<>'PLATFORM_FEE';"
Check "V4-6 平台侧无课时费入账（可支配课时费余额=0）" ($platformAbuse -eq "0") "实际 $platformAbuse 行"
$earn = (Invoke-RestMethod -Uri "$Api/v1/teacher/earnings" -Headers $t1.auth).data
$earnItem = $earn.items | Where-Object { $_.lessonNo -eq $l4 }
Check "V4-7 教师收入明细 net=$net" ($earnItem -and $earnItem.netAmount -eq $net) ($earn | ConvertTo-Json -Depth 4)

# ---------- V5 未确认超时转仲裁 ----------
$o5 = NewOrder $guardian $teacherNo $unitPrice 1 "V5-$stamp"
$o5no = $o5.orderNo; $l5 = $o5.lessonNos[0]
InvokeJson "Post" "$Api/v1/teacher/lessons/$l5/finish" ($t1.auth) @{} | Out-Null
MysqlQuery "UPDATE lesson SET confirm_deadline = UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE WHERE lesson_no='$l5';" | Out-Null
$arbStatus = ""
for ($i = 0; $i -lt 80; $i++) {
    Start-Sleep -Seconds 2
    $arbStatus = SqlScalar "ds_domain" "SELECT status FROM lesson WHERE lesson_no='$l5';"
    if ($arbStatus -eq "PENDING_ARBITRATION") { break }
}
Check "V5-1 超时扫描推进课次 PENDING_ARBITRATION" ($arbStatus -eq "PENDING_ARBITRATION") "实际 $arbStatus"
$l5Ledger = SqlScalar "ds_settlement" "SELECT COUNT(*) FROM settlement_ledger WHERE lesson_no='$l5';"
Check "V5-2 待仲裁课次既不结算也不退款" ($l5Ledger -eq "0") "实际 $l5Ledger 行"

# ---------- V6 评价与积分 ----------
$review1 = InvokeJson "Post" "$Api/v1/orders/$o4no/lessons/$l4/reviews" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    reviewerRole = "GUARDIAN"; scores = @{ clarity = 5; patience = 4; effectiveness = 5; punctuality = 5 }; content = "很满意"
}
$review2 = InvokeJson "Post" "$Api/v1/orders/$o4no/lessons/$l4/reviews" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    reviewerRole = "STUDENT"; scores = @{ clarity = 4; patience = 5; effectiveness = 4; punctuality = 5 }; content = "老师很好"; proxyByGuardian = $true
}
Check "V6-1 家长/学生评价各自 201" ($review1.data.reviewerRole -eq "GUARDIAN" -and $review2.data.reviewerRole -eq "STUDENT") "$($review1.data.reviewerRole)/$($review2.data.reviewerRole)"
$dupRejected = $false
try {
    InvokeJson "Post" "$Api/v1/orders/$o4no/lessons/$l4/reviews" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
        reviewerRole = "STUDENT"; scores = @{ clarity = 3; patience = 3; effectiveness = 3; punctuality = 3 }; content = "重复评价"
    } | Out-Null
} catch { if ($_.Exception.Response.StatusCode.value__ -eq 409) { $dupRejected = $true } }
Check "V6-2 同课次同角色重复评价 409" $dupRejected "期望 409"
$reviewCount = SqlScalar "ds_domain" "SELECT COUNT(*) FROM review WHERE lesson_no='$l4';"
Check "V6-3 review 表仅两条（一单一评）" ($reviewCount -eq "2") "实际 $reviewCount"

MysqlQuery "INSERT INTO credit_event (event_no, teacher_id, event_type, source_no, delta, occurred_at) VALUES ('CE-$stamp', $teacherId, 'ADJUST', 'E2E-$stamp', 300, UTC_TIMESTAMP(3));" | Out-Null
$credit = (Invoke-RestMethod -Uri "$Api/v1/teacher/credit/redemptions" -Headers $t1.auth).data
Check "V6-4 积分可查且可用余额=300" ($credit.availablePoints -eq 300) "实际 $($credit.availablePoints)"
$redeem = InvokeJson "Post" "$Api/v1/teacher/credit/redemptions" ($t1.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ itemType = "EXPOSURE_QUOTA" }
Check "V6-5 兑换曝光配额后剩余积分减少 100" ($redeem.data.itemType -eq "EXPOSURE_QUOTA" -and $redeem.data.remainingPoints -eq 200) ($redeem | ConvertTo-Json -Depth 4)
$activeRejected = $false
try {
    InvokeJson "Post" "$Api/v1/teacher/credit/redemptions" ($t1.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ itemType = "EXPOSURE_QUOTA" } | Out-Null
} catch { if ($_.Exception.Response.StatusCode.value__ -eq 409) { $activeRejected = $true } }
Check "V6-6 同类权益生效期内重复兑换 409" $activeRejected "期望 409"
$cashRejected = $false; $cashStatus = 0
try {
    InvokeJson "Post" "$Api/v1/teacher/credit/redemptions" ($t1.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ itemType = "CASH" } | Out-Null
} catch { $cashStatus = $_.Exception.Response.StatusCode.value__; if ($cashStatus -eq 422) { $cashRejected = $true } }
Check "V6-7 CASH 兑换 422 且不扣分" ($cashRejected -and ((Invoke-RestMethod -Uri "$Api/v1/teacher/credit/redemptions" -Headers $t1.auth).data.availablePoints -eq 200)) "status=$cashStatus"
$moneyCols = SqlScalar "ds_domain" "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='ds_domain' AND table_name='credit_redemption' AND (column_name LIKE '%amount%' OR column_name LIKE '%price%' OR column_name LIKE '%fee%');"
Check "V6-8 credit_redemption 无任何金额字段" ($moneyCols -eq "0") "实际 $moneyCols 列"

# ---------- V7 换师与退费 ----------
$o7 = NewOrder $guardian $teacherNo $unitPrice 3 "V7-$stamp"
$o7no = $o7.orderNo; $l7 = $o7.lessonNos[0]
InvokeJson "Post" "$Api/v1/teacher/lessons/$l7/finish" ($t1.auth) @{} | Out-Null
InvokeJson "Post" "$Api/v1/orders/$o7no/lessons/$l7/confirm" ($guardian.auth + @{ "Idempotency-Key" = "confirm-$l7" }) @{} | Out-Null
$switch1 = InvokeJson "Post" "$Api/v1/orders/$o7no/switch-teacher" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ reasonCode = "PACE_SLOW" }
Check "V7-1 换师 202 且可退=未消课 2 节" ($switch1.data.refundableAmount -eq ($unitPrice * 2) -and $switch1.data.switchCount -eq 1) ($switch1 | ConvertTo-Json -Depth 4)
Check "V7-2 待仲裁金额单列（本次为 0）" ($switch1.data.pendingArbitrationAmount -eq 0) "实际 $($switch1.data.pendingArbitrationAmount)"
$switch2 = InvokeJson "Post" "$Api/v1/orders/$o7no/switch-teacher" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ reasonCode = "EFFECT" }
Check "V7-3 同一课时包换师次数累计=2" ($switch2.data.switchCount -eq 2) "实际 $($switch2.data.switchCount)"
$refund = InvokeJson "Post" "$Api/v1/orders/$o7no/refunds" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ reasonCode = "SCHEDULE_CONFLICT" }
Check "V7-4 退费受理金额=未消课部分" ($refund.data.amount -eq ($unitPrice * 2)) "实际 $($refund.data.amount)"
$notices = (Invoke-RestMethod -Uri "$Api/v1/teacher/switch-notices" -Headers $t1.auth).data
$notice = @($notices) | Where-Object { $_.switchNo -eq $switch1.data.switchNo }
$noticeJson = ($notice | ConvertTo-Json -Depth 4)
Check "V7-5 教师端可见脱敏原因（含原因码与描述）" ($notice -and $notice.reasonCode -eq "PACE_SLOW" -and (DecodeUtf8 $notice.reasonText) -eq "教学节奏与预期不符") $noticeJson
Check "V7-6 换师通知不含家长/学生身份字段" ($noticeJson -notmatch "guardian|student|accountId|phone") $noticeJson

# ---------- V8 教师全量导出 ----------
$export = InvokeJson "Post" "$Api/v1/teacher/export" ($t1.auth) @{}
Check "V8-1 导出受理 202 并包含四类明细" ($export.data.status -eq "DONE" -and (@($export.data.includes) -join ",") -eq "CREDENTIALS,REVIEWS,TRANSACTIONS,CREDITS") ($export | ConvertTo-Json -Depth 4)
$taskNo = $export.data.taskNo
$taskRow = SqlScalar "ds_domain" "SELECT CONCAT(status, '/', includes, '/', file_digest) FROM export_task WHERE task_no='$taskNo';"
Check "V8-2 export_task 落库 DONE 且四类" ($taskRow -like "DONE/CREDENTIALS,REVIEWS,TRANSACTIONS,CREDITS/*") "实际 $taskRow"
$tmp = Join-Path $env:TEMP "$taskNo.json"
Invoke-WebRequest -Uri "$Api/v1/teacher/export/$taskNo/download?token=$($export.data.downloadToken)" -Headers $t1.auth -OutFile $tmp -UseBasicParsing | Out-Null
$digest = (Get-FileHash -Algorithm SHA256 -Path $tmp).Hash.ToLower()
$dbDigest = ($taskRow -split "/")[2]
Check "V8-3 下载文件 SHA-256 = file_digest" ($digest -eq $dbDigest) "file=$digest db=$dbDigest"
$raw = Get-Content $tmp -Raw -Encoding UTF8
$doc = $raw | ConvertFrom-Json
$sections = $doc.sections
$sectionNames = @($sections.PSObject.Properties.Name) -join ","
Check "V8-4 导出文件四类章节齐全" ($sectionNames -eq "CREDENTIALS,CREDITS,REVIEWS,TRANSACTIONS") "实际 $sectionNames"
$credCount = SqlScalar "ds_domain" "SELECT COUNT(*) FROM credential WHERE teacher_no='$teacherNo';"
$reviewCount8 = SqlScalar "ds_domain" "SELECT COUNT(*) FROM review WHERE teacher_id=$teacherId;"
$snapshotCount = SqlScalar "ds_domain" "SELECT COUNT(*) FROM credit_snapshot WHERE teacher_id=$teacherId;"
$txCount = SqlScalar "ds_domain" "SELECT (SELECT COUNT(*) FROM ``order`` WHERE teacher_id=$teacherId) + (SELECT COUNT(*) FROM lesson WHERE teacher_id=$teacherId);"
Check "V8-5 资质明细与库内一致" ($sections.CREDENTIALS.rowCount -eq [int]$credCount) "导出=$($sections.CREDENTIALS.rowCount) 库=$credCount"
Check "V8-6 评价明细与库内一致" ($sections.REVIEWS.rowCount -eq [int]$reviewCount8) "导出=$($sections.REVIEWS.rowCount) 库=$reviewCount8"
Check "V8-7 成交明细与库内订单+课次一致" ($sections.TRANSACTIONS.rowCount -eq [int]$txCount) "导出=$($sections.TRANSACTIONS.rowCount) 库=$txCount"
Check "V8-8 积分明细与库内快照一致" ($sections.CREDITS.rowCount -eq [int]$snapshotCount) "导出=$($sections.CREDITS.rowCount) 库=$snapshotCount"
Check "V8-9 导出文件不含其他教师数据" ($raw -notmatch [regex]::Escape($teacherNo2)) "出现他师编号 $teacherNo2"

# ---------- V9 一键求助 ----------
$sos1 = InvokeJson "Post" "$Api/v1/teacher/safety/sos" ($t1.auth) @{ lessonNo = $l4; latitude = 39.9042; longitude = 116.4074 }
Check "V9-1 SOS 202 双通道已通知" ($sos1.data.sosNo -and $sos1.data.notifiedGuardian -eq $true -and $sos1.data.notifiedOps -eq $true) ($sos1 | ConvertTo-Json -Depth 4)
$sos2 = InvokeJson "Post" "$Api/v1/teacher/safety/sos" ($t1.auth) @{ lessonNo = $l4; latitude = 39.9043; longitude = 116.4075 }
Check "V9-2 5 分钟内重复求助合并同一单号" ($sos2.data.sosNo -eq $sos1.data.sosNo) "$($sos2.data.sosNo) vs $($sos1.data.sosNo)"
$sosRow = SqlScalar "ds_domain" "SELECT CONCAT(COUNT(*), '/', MIN(latitude), '/', MIN(longitude)) FROM safety_event WHERE lesson_no='$l4' AND event_type='SOS';"
Check "V9-3 求助记录唯一且含坐标" ($sosRow -like "1/39.9042*/116.4074*") "实际 $sosRow"
$outbox = SqlScalar "ds_domain" "SELECT payload FROM outbox_message WHERE event_type='SOS_TRIGGERED' AND aggregate_no='$($sos1.data.sosNo)' ORDER BY id DESC LIMIT 1;"
Check "V9-4 求助通知事件含 GUARDIAN/OPS 双通道" ($outbox -match "GUARDIAN" -and $outbox -match "OPS") $outbox
$prevEap = $ErrorActionPreference; $ErrorActionPreference = "Continue"
$deleteOut = (& python "$PSScriptRoot/mysql-query.py" ds_domain "DELETE FROM safety_event WHERE sos_no='$($sos1.data.sosNo)';" 2>&1 | ForEach-Object { "$_" }) -join "`n"
$ErrorActionPreference = $prevEap
Check "V9-5 求助记录不可删除（触发器兜底）" ($deleteOut -match "append-only") $deleteOut

# ---------- 日对账不变量 ----------
$escrowIn = SqlScalar "ds_settlement" "SELECT COALESCE(SUM(amount), 0) FROM settlement_ledger WHERE entry_type='ESCROW_IN';"
$acctIn = SqlScalar "ds_settlement" "SELECT COALESCE(SUM(total_in), 0) FROM escrow_account;"
Check "R1 对账不变量：ESCROW_IN 台账累计 = 托管账户 total_in 累计" ($escrowIn -eq $acctIn) "ledger=$escrowIn account=$acctIn"
$diffs = SqlScalar "ds_settlement" "SELECT COUNT(*) FROM reconcile_batch WHERE diff_amount <> 0;"
Check "R2 reconcile_batch 无差异批次" ($diffs -eq "0") "实际 $diffs 个 DIFF 批次"

Remove-Item $tmp -ErrorAction SilentlyContinue
Write-Host ""
Write-Host ("=== 结果: {0} 通过 / {1} 失败 ===" -f $script:pass, $script:fail)
if ($script:fail -gt 0) { exit 1 }
