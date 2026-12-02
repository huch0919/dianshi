# quickstart V3 试课 -> 三方评价 -> 全额退款 + 下单 -> 托管入账：端到端验收脚本
# 前置：Compose 五容器 healthy；platform-bootstrap 已启动且 MQ_ENABLED=true（托管事件驱动 IN_ESCROW）
# 用法：powershell -File e2e-v3-booking.ps1
param(
    [string]$Api = "http://127.0.0.1:8080",
    [string]$Es = "http://127.0.0.1:9200",
    [string]$DockerExe = "D:\Workbeach\Docker\resources\bin\docker.exe",
    [string]$EscrowSecret = "dianshi-escrow-dev-secret-0123456789abcdef"
)

$ErrorActionPreference = "Stop"
$script:pass = 0
$script:fail = 0

function Check($name, $condition, $detail) {
    if ($condition) { $script:pass++; Write-Host ("[PASS] {0}" -f $name) }
    else { $script:fail++; Write-Host ("[FAIL] {0} :: {1}" -f $name, $detail) }
}

function Json($obj) { , [System.Text.Encoding]::UTF8.GetBytes((ConvertTo-Json -InputObject $obj -Depth 8)) }
function InvokeJson($method, $uri, $headers, $bodyObj) {
    Invoke-RestMethod -Method $method -Uri $uri -Headers $headers `
        -ContentType "application/json; charset=utf-8" -Body ([byte[]] (Json $bodyObj))
}
function Token($username, $role) {
    $r = InvokeJson "Post" "$Api/v1/auth/token" @{} @{ username = $username; role = $role }
    @{ auth = @{ Authorization = "Bearer " + $r.token } }
}
function MysqlQuery($sql) {
    $prev = $ErrorActionPreference; $ErrorActionPreference = "Continue"
    $out = & $DockerExe exec dianshi-mysql mysql -uroot -proot_dev ds_domain -N -e $sql 2>&1 |
        Where-Object { "$_" -notmatch "Using a password" }
    $ErrorActionPreference = $prev
    $text = ($out | ForEach-Object { "$_" }) -join "`n"
    if ($text -match "ERROR") { throw "MySQL 执行失败: $text" }
    return $out
}
function MysqlSettle($sql) {
    $prev = $ErrorActionPreference; $ErrorActionPreference = "Continue"
    $out = & $DockerExe exec dianshi-mysql mysql -uroot -proot_dev ds_settlement -N -e $sql 2>&1 |
        Where-Object { "$_" -notmatch "Using a password" }
    $ErrorActionPreference = $prev
    $text = ($out | ForEach-Object { "$_" }) -join "`n"
    if ($text -match "ERROR") { throw "MySQL 执行失败: $text" }
    return $out
}
function EsDoc($id) {
    try { $r = Invoke-RestMethod -Uri "$Es/teacher_index/_doc/$id" -Method Get; @{ found = $r.found } }
    catch { @{ found = $false } }
}

# 托管回调签名：t=<unix秒>,n=<nonce>,v1=<hex(hmac_sha256(secret, t.n.rawBody))>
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

$stamp = Get-Date -Format "yyyyMMddHHmmss"
Write-Host "=== V3 试课/评价/退款 + 下单/托管 E2E ==="
$unitPrice = 20000

# ---------- 场景 A：教师与需求 ----------
$ops = Token "e2e-ops3-$stamp" "OPS"
$t1 = Token "e2e-bk-t1-$stamp" "TEACHER"
$app1 = InvokeJson "Post" "$Api/v1/teacher/applications" ($t1.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    realNameRef = "PR-V3-$stamp-1"
    certificates = @(@{ type = "TEACHER_QUALIFICATION"; certNo = "CQ-V3-1"; issuedAt = "2020-07-01"; expireAt = "2030-07-01" })
    education = "本科·数学"; teachYears = 6
}
$teacherNo1 = (Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $t1.auth).data.teacherNo
$avail = "JSON_ARRAY(JSON_OBJECT('dayOfWeek',3,'startTime','18:00','endTime','20:00'))"
MysqlQuery "UPDATE teacher SET subject_codes=JSON_ARRAY('MATH'), grade_band='PRIMARY', price_per_lesson=$unitPrice, availability=$avail, base_location=ST_SRID(Point(116.4100, 39.9042), 4326), radius_m=5000 WHERE teacher_no='$teacherNo1';" | Out-Null
InvokeJson "Post" "$Api/v1/ops/verify/applications/$($app1.data.applicationNo)/approve" $ops.auth @{} | Out-Null
Start-Sleep -Milliseconds 800
Check "A1 教师 $teacherNo1 入 ES 索引" ((EsDoc $teacherNo1).found) "ES 未命中"

$t2 = Token "e2e-bk-t2-$stamp" "TEACHER"
$app2 = InvokeJson "Post" "$Api/v1/teacher/applications" ($t2.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    realNameRef = "PR-V3-$stamp-2"
    certificates = @(@{ type = "TEACHER_QUALIFICATION"; certNo = "CQ-V3-2"; issuedAt = "2021-07-01"; expireAt = "2030-07-01" })
    education = "本科·数学"; teachYears = 3
}
$teacherNo2 = (Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $t2.auth).data.teacherNo
MysqlQuery "UPDATE teacher SET subject_codes=JSON_ARRAY('MATH'), grade_band='PRIMARY', price_per_lesson=22000, availability=$avail, base_location=ST_SRID(Point(116.4120, 39.9042), 4326), radius_m=5000 WHERE teacher_no='$teacherNo2';" | Out-Null
InvokeJson "Post" "$Api/v1/ops/verify/applications/$($app2.data.applicationNo)/approve" $ops.auth @{} | Out-Null

$guardian = Token "e2e-bk-g-$stamp" "GUARDIAN"
$demand = InvokeJson "Post" "$Api/v1/demands" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    studentNo = "ST-V3-$stamp"; gradeBand = "PRIMARY"
    weakSubjects = @("MATH"); personalityTags = @("耐心")
    learningGoal = "数学培优"; budgetMin = 8000; budgetMax = 30000
    timeSlots = @(@{ dayOfWeek = 3; startTime = "18:00"; endTime = "20:00" })
    mode = "OFFLINE"; locationHint = "39.9042,116.4074"
    guardianConsent = @{ confirmed = $true; policyVersion = "v1.0"; channel = "APP" }
}
$demandNo = $demand.data.demandNo
Check "A2 建档成功 demandNo=$demandNo" ($demand.data.minorFlag -eq $true) ($demand | ConvertTo-Json -Depth 4)

# ---------- 场景 B：试课预约 ----------
$startAt = (Get-Date).AddDays(1).ToUniversalTime().ToString("yyyy-MM-ddT10:00:00Z")
$endAt = (Get-Date).AddDays(1).ToUniversalTime().ToString("yyyy-MM-ddT12:00:00Z")
$trial = InvokeJson "Post" "$Api/v1/trials" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    demandNo = $demandNo; teacherNo = $teacherNo1; startAt = $startAt; endAt = $endAt; mode = "OFFLINE"
}
Check "B1 试课预约成功 BOOKED 且明码低价=单价50%" ($trial.data.status -eq "BOOKED" -and $trial.data.price -eq ($unitPrice / 2)) ($trial | ConvertTo-Json -Depth 4)
$trialNo = $trial.data.trialNo

$dupRejected = $false
try {
    InvokeJson "Post" "$Api/v1/trials" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
        demandNo = $demandNo; teacherNo = $teacherNo1
        startAt = (Get-Date).AddDays(2).ToUniversalTime().ToString("yyyy-MM-ddT10:00:00Z")
        endAt = (Get-Date).AddDays(2).ToUniversalTime().ToString("yyyy-MM-ddT12:00:00Z")
        mode = "OFFLINE"
    } | Out-Null
} catch { if ($_.Exception.Response.StatusCode.value__ -eq 409) { $dupRejected = $true } }
Check "B2 同一师生二次试课返回 409（优惠已用）" $dupRejected "期望 409"

$overlapRejected = $false
try {
    InvokeJson "Post" "$Api/v1/trials" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
        demandNo = $demandNo; teacherNo = $teacherNo2; startAt = $startAt; endAt = $endAt; mode = "OFFLINE"
    } | Out-Null
} catch { if ($_.Exception.Response.StatusCode.value__ -eq 409) { $overlapRejected = $true } }
Check "B3 学生同一时段互斥预约返回 409（冲突原因）" $overlapRejected "期望 409"

# ---------- 场景 C：三方评价（fixture：SQL 推进 COMPLETED） ----------
MysqlQuery "UPDATE trial_lesson SET status='COMPLETED' WHERE trial_no='$trialNo';" | Out-Null
$roles = @(
    @{ reviewerRole = "GUARDIAN"; scores = @{ clarity = 5; patience = 4; effectiveness = 5; punctuality = 5 } },
    @{ reviewerRole = "STUDENT"; scores = @{ clarity = 4; patience = 5; effectiveness = 4; punctuality = 5 }; proxyByGuardian = $true },
    @{ reviewerRole = "TEACHER"; scores = @{ clarity = 5; patience = 5; effectiveness = 4; punctuality = 4 } }
)
$reviewOk = $true
foreach ($r in $roles) {
    try { InvokeJson "Post" "$Api/v1/trials/$trialNo/reviews" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $r | Out-Null }
    catch { $reviewOk = $false }
}
Check "C1 三方评价各自提交成功" $reviewOk "任一角色提交失败"
$dupReviewRejected = $false
try {
    InvokeJson "Post" "$Api/v1/trials/$trialNo/reviews" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $roles[0] | Out-Null
} catch { if ($_.Exception.Response.StatusCode.value__ -eq 409) { $dupReviewRejected = $true } }
Check "C2 同角色二次评价返回 409（一单一评）" $dupReviewRejected "期望 409"
$reviewCount = (Invoke-RestMethod -Uri "$Api/v1/trials/$trialNo/reviews" -Headers $guardian.auth).data.Count
Check "C3 三方评价互不影响可查" ($reviewCount -eq 3) ("实际 $reviewCount 条")

# ---------- 场景 D：首课全额退款（无需举证 + 幂等） ----------
$refund = InvokeJson "Post" "$Api/v1/trials/$trialNo/refund" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{}
Check "D1 全额退款 202 受理无需材料" ($refund.data.amount -eq ($unitPrice / 2) -and $refund.data.refundNo) ($refund | ConvertTo-Json -Depth 4)
$refund2 = InvokeJson "Post" "$Api/v1/trials/$trialNo/refund" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{}
Check "D2 重复申请返回同一 refundNo（不产生第二条流水）" ($refund2.data.refundNo -eq $refund.data.refundNo) "$($refund2.data.refundNo) vs $($refund.data.refundNo)"
$refundRows = MysqlSettle "SELECT COUNT(*) FROM refund_record WHERE trial_no='$trialNo';"
Check "D3 refund_record 仅一条" ("$refundRows" -eq "1") ("实际 $refundRows 行")
$trialAfter = (Invoke-RestMethod -Uri "$Api/v1/trials/$trialNo" -Headers $guardian.auth).data
Check "D4 试课状态 REFUNDED" ($trialAfter.status -eq "REFUNDED") "实际 $($trialAfter.status)"

# ---------- 场景 E：下单锁价与托管入账 ----------
$order = InvokeJson "Post" "$Api/v1/orders" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    demandNo = $demandNo; teacherNo = $teacherNo1; packageLessons = 10; expectedUnitPrice = $unitPrice
}
Check "E1 下单 201 CREATED 总额=课时x单价" ($order.data.status -eq "CREATED" -and $order.data.totalAmount -eq ($unitPrice * 10)) ($order | ConvertTo-Json -Depth 4)
Check "E2 platformFeeBps=1200(T1) 且在契约区间" ($order.data.platformFeeBps -eq 1200 -and $order.data.platformFeeBps -ge 800 -and $order.data.platformFeeBps -le 1200) "实际 $($order.data.platformFeeBps)"
$orderNo = $order.data.orderNo

$priceMismatch = $false
try {
    InvokeJson "Post" "$Api/v1/orders" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
        demandNo = $demandNo; teacherNo = $teacherNo1; packageLessons = 10; expectedUnitPrice = ($unitPrice + 1000)
    } | Out-Null
} catch { if ($_.Exception.Response.StatusCode.value__ -eq 409) { $priceMismatch = $true } }
Check "E3 期望单价与明码价不符返回 409" $priceMismatch "期望 409"

$body = '{"escrowTxnNo":"ESC-' + $stamp + '-01","orderNo":"' + $orderNo + '","eventType":"DEPOSIT","status":"SUCCESS","amountCents":' + ($unitPrice * 10) + ',"currency":"CNY","occurredAt":"' + (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ") + '"}'
$ack = EscrowCallback $body
Check "E4 托管入账回调 200 received=true" ($ack.received -eq $true -and $ack.duplicate -eq $false) ($ack | ConvertTo-Json)

$orderStatus = "CREATED"
for ($i = 0; $i -lt 15; $i++) {
    Start-Sleep -Seconds 2
    $orderStatus = (Invoke-RestMethod -Uri "$Api/v1/orders/$orderNo" -Headers $guardian.auth).data.status
    if ($orderStatus -eq "IN_ESCROW") { break }
}
Check "E5 托管事件驱动订单 IN_ESCROW（MQ 消费）" ($orderStatus -eq "IN_ESCROW") "30s 内实际 $orderStatus"
$escrowTxn = (Invoke-RestMethod -Uri "$Api/v1/orders/$orderNo" -Headers $guardian.auth).data.escrowTxnNo
Check "E6 订单回写 escrowTxnNo" ($escrowTxn -eq "ESC-$stamp-01") "实际 $escrowTxn"

$ack2 = EscrowCallback $body
Check "E7 同 escrowTxnNo 重推 duplicate=true" ($ack2.received -eq $true -and $ack2.duplicate -eq $true) ($ack2 | ConvertTo-Json)

$badBody = '{"escrowTxnNo":"ESC-' + $stamp + '-02","orderNo":"' + $orderNo + '","eventType":"DEPOSIT","status":"SUCCESS","amountCents":199999,"currency":"CNY","occurredAt":"' + (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ") + '"}'
EscrowCallback $badBody | Out-Null
$processStatus = MysqlSettle "SELECT process_status FROM escrow_callback WHERE escrow_txn_no='ESC-$stamp-02';"
$ledgerCount = MysqlSettle "SELECT COUNT(*) FROM settlement_ledger WHERE order_no='$orderNo';"
Check "E8 金额不符 process_status=FAILED 且不入账" ("$processStatus" -eq "FAILED" -and "$ledgerCount" -eq "1") ("status=$processStatus ledger=$ledgerCount")

$acct = MysqlSettle "SELECT total_in, total_settled, balance FROM escrow_account WHERE order_no='$orderNo';"
Check "E9 托管账户 balance=total_in=总额 且 total_settled=0" ("$acct" -eq "$($unitPrice * 10)`t0`t$($unitPrice * 10)") "实际 $acct"
$ledgerRow = MysqlSettle "SELECT entry_type, party, direction, amount FROM settlement_ledger WHERE order_no='$orderNo' AND entry_type='ESCROW_IN';"
Check "E10 台账 ESCROW_IN party=ESCROW direction=1" ("$ledgerRow" -like "ESCROW_IN`tESCROW`t1`t$($unitPrice * 10)") "实际 $ledgerRow"

$auditAfter = MysqlQuery "SELECT after FROM audit_log WHERE action='ORDER_CREATED' ORDER BY id DESC LIMIT 1;"
Check "E11 下单审计含 unit_price/platform_fee_bps/fee_tier" ($auditAfter -match "unit_price" -and $auditAfter -match "platform_fee_bps" -and $auditAfter -match "fee_tier") ($auditAfter | Out-String)

Write-Host ""
Write-Host ("=== 结果: {0} 通过 / {1} 失败 ===" -f $script:pass, $script:fail)
if ($script:fail -gt 0) { exit 1 }
