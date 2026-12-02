# quickstart V1 建档 → 匹配 → 追问理由：端到端验收脚本
# 前置：Compose 栈五容器 healthy；platform-bootstrap 已在 127.0.0.1:8080 启动（含 demand/matching）
# 教师资料通过真实流程灌入：提交入驻 → SQL 补齐学科/学段/单价/时段/坐标 → 运营通过（触发 ES 索引）
# 用法：powershell -File e2e-v1-matching.ps1
param(
    [string]$Api = "http://127.0.0.1:8080",
    [string]$Es = "http://127.0.0.1:9200",
    [string]$DockerExe = "D:\Workbeach\Docker\resources\bin\docker.exe"
)

$ErrorActionPreference = "Stop"
$script:pass = 0
$script:fail = 0

function Check($name, $condition, $detail) {
    if ($condition) {
        $script:pass++
        Write-Host ("[PASS] {0}" -f $name)
    } else {
        $script:fail++
        Write-Host ("[FAIL] {0} :: {1}" -f $name, $detail)
    }
}

# PS5 编码陷阱：-InputObject 防管道枚举包数组；前置逗号防 byte[] 展开
function Json($obj) {
    $text = ConvertTo-Json -InputObject $obj -Depth 8
    , [System.Text.Encoding]::UTF8.GetBytes($text)
}

function InvokeJson($method, $uri, $headers, $bodyObj) {
    $bytes = [byte[]] (Json $bodyObj)
    Invoke-RestMethod -Method $method -Uri $uri -Headers $headers `
        -ContentType "application/json; charset=utf-8" -Body $bytes
}

function Token($username, $role) {
    $r = InvokeJson "Post" "$Api/v1/auth/token" @{} @{ username = $username; role = $role }
    return @{ token = $r.token; auth = @{ Authorization = "Bearer " + $r.token } }
}

function MysqlQuery($sql) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $out = & $DockerExe exec dianshi-mysql mysql -uroot -proot_dev ds_domain -N -e $sql 2>&1 |
        Where-Object { "$_" -notmatch "Using a password" }
    $ErrorActionPreference = $prev
    $text = ($out | ForEach-Object { "$_" }) -join "`n"
    if ($text -match "ERROR") { throw "MySQL 执行失败: $text" }
    return $out
}

function EsDoc($index, $id) {
    try {
        $r = Invoke-RestMethod -Uri "$Es/$index/_doc/$id" -Method Get
        return @{ found = $r.found; source = $r._source }
    } catch {
        return @{ found = $false }
    }
}

$stamp = Get-Date -Format "yyyyMMddHHmmss"
Write-Host "=== V1 建档 → 匹配 → 追问理由 E2E ==="

# ---------- 场景 A：未成年人建档守卫 ----------
$guardian = Token "e2e-guardian-$stamp" "GUARDIAN"
$ops = Token "e2e-ops2-$stamp" "OPS"

$baseDemand = @{
    studentNo = "ST-$stamp-01"
    gradeBand = "PRIMARY"
    weakSubjects = @("MATH")
    personalityTags = @("耐心引导")
    learningGoal = "五年级数学培优，期中目标 90 分"
    budgetMin = 10000
    budgetMax = 30000
    timeSlots = @(
        @{ dayOfWeek = 3; startTime = "18:00"; endTime = "20:00" },
        @{ dayOfWeek = 6; startTime = "09:00"; endTime = "11:00" }
    )
    mode = "OFFLINE"
    locationHint = "39.9042,116.4074"
}

$noConsentRejected = $false
try {
    $bad = $baseDemand.Clone()
    InvokeJson "Post" "$Api/v1/demands" $guardian.auth $bad | Out-Null
} catch {
    if ($_.Exception.Response.StatusCode.value__ -eq 422) { $noConsentRejected = $true }
}
Check "A1 未成年缺 guardianConsent 返回 422" $noConsentRejected "期望 422 实际通过"

$demand = InvokeJson "Post" "$Api/v1/demands" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) ($baseDemand + @{ guardianConsent = @{ confirmed = $true; policyVersion = "v1.0"; channel = "APP" } })
Check "A2 建档成功 minorFlag=true" ($demand.code -eq 0 -and $demand.data.minorFlag -eq $true) ($demand | ConvertTo-Json -Depth 5)
Check "A3 consentStatus=GRANTED 且 consentRef 非空" ($demand.data.consentStatus -eq "GRANTED" -and $demand.data.consentRef) ($demand.data | ConvertTo-Json)
$demandNo = $demand.data.demandNo

# ---------- 场景 B：灌入 4 名可匹配教师（真实流程：提交 → 补资料 → 审核通过） ----------
$lat = 39.9042; $lon = 116.4074
$teacherNos = @()
for ($i = 1; $i -le 4; $i++) {
    $t = Token "e2e-match-t$i-$stamp" "TEACHER"
    $submit = @{
        realNameRef = "PR-V1-$stamp-$i"
        certificates = @(@{ type = "TEACHER_QUALIFICATION"; certNo = "CQ-V1-$stamp-$i"; issuedAt = "2020-07-01"; expireAt = "2030-07-01" })
        education = "本科·数学"
        teachYears = 4
    }
    $app = InvokeJson "Post" "$Api/v1/teacher/applications" ($t.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $submit
    $teacherNo = (Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $t.auth).data.teacherNo

    $dlon = 0.004 * $i   # 约 340m*i 的经度偏移
    $price = 15000 + 1000 * $i
    $radius = 3000 + 1500 * $i
    # PS5.1 原生参数会把内嵌双引号吞掉，JSON 列一律用 JSON_ARRAY/JSON_OBJECT 构造
    $avail = "JSON_ARRAY(JSON_OBJECT('dayOfWeek',3,'startTime','18:00','endTime','20:00'),JSON_OBJECT('dayOfWeek',6,'startTime','09:00','endTime','11:00'))"
    MysqlQuery "UPDATE teacher SET subject_codes=JSON_ARRAY('MATH'), grade_band='PRIMARY', price_per_lesson=$price, availability=$avail, base_location=ST_SRID(Point($($lon + $dlon), $lat), 4326), radius_m=$radius WHERE teacher_no='$teacherNo';" | Out-Null
    InvokeJson "Post" "$Api/v1/ops/verify/applications/$($app.data.applicationNo)/approve" $ops.auth @{} | Out-Null
    Start-Sleep -Milliseconds 800
    $doc = EsDoc "teacher_index" $teacherNo
    $teacherNos += $teacherNo
    Check "B$i 教师 $teacherNo 审核通过并进入 ES 索引" ($doc.found -and $doc.source.gradeBand -eq "PRIMARY") ("found={0}" -f $doc.found)
}

# ---------- 场景 C：发起匹配 ----------
$match = InvokeJson "Post" "$Api/v1/matches" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ demandNo = $demandNo; limit = 5 }
Check "C1 匹配返回 200 且 weightVersion=W1" ($match.code -eq 0 -and $match.data.weightVersion -eq "W1") ($match | ConvertTo-Json -Depth 6)
$cands = @($match.data.candidates)
Check "C2 候选 3-5 位" ($cands.Count -ge 3 -and $cands.Count -le 5) ("实际 $($cands.Count) 位")
$sixOk = $true
foreach ($c in $cands) {
    $codes = @($c.reasons | ForEach-Object { $_.featureCode })
    if ($codes.Count -ne 6) { $sixOk = $false }
}
Check "C3 每位候选 reasons 恰含六项特征" $sixOk ($cands[0].reasons | ConvertTo-Json -Depth 4)
$sumOk = $true
foreach ($c in $cands) {
    $sum = ($c.reasons | Measure-Object -Property contribution -Sum).Sum
    if ($sum -ne $c.totalScore) { $sumOk = $false }
}
Check "C4 Σ contribution = totalScore" $sumOk "求和不一致"
$sorted = $true
for ($i = 1; $i -lt $cands.Count; $i++) {
    if ($cands[$i].totalScore -gt $cands[$i - 1].totalScore) { $sorted = $false }
}
Check "C5 候选按 totalScore 降序" $sorted ($cands | ForEach-Object { "$($_.teacherNo):$($_.totalScore)" }) 
$matchNo = $match.data.matchNo

# ---------- 场景 D：重复匹配幂等且顺序一致 ----------
$match2 = InvokeJson "Post" "$Api/v1/matches" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ demandNo = $demandNo; limit = 5 }
$order1 = ($cands | ForEach-Object { $_.teacherNo }) -join ","
$order2 = (@($match2.data.candidates) | ForEach-Object { $_.teacherNo }) -join ","
Check "D1 同档案同版本重复匹配返回同一 matchNo" ($match2.data.matchNo -eq $matchNo) ("$($match2.data.matchNo) vs $matchNo")
Check "D2 候选顺序一致（可复现）" ($order2 -eq $order1) "$order2 vs $order1"

# ---------- 场景 E：追问理由逐项一致 ----------
$first = $cands[0]
$explain = InvokeJson "Post" "$Api/v1/matches/$matchNo/teachers/$($first.teacherNo)/explain" $guardian.auth @{}
Check "E1 追问返回 200 且 totalScore 相等" ($explain.data.totalScore -eq $first.totalScore) ("$($explain.data.totalScore) vs $($first.totalScore)")
$explainOk = $true
foreach ($r in $explain.data.reasons) {
    $orig = $first.reasons | Where-Object { $_.featureCode -eq $r.featureCode }
    if (-not $orig -or $orig.weightBps -ne $r.weightBps -or $orig.contribution -ne $r.contribution -or $orig.evidence -ne $r.evidence) { $explainOk = $false }
}
Check "E2 追问 reasons 与首次展示逐项相等" $explainOk ($explain.data.reasons | ConvertTo-Json -Depth 4)

# ---------- 场景 F：候选不足 → 409 + 放宽建议 → 一键放宽重匹配 ----------
$narrow = $baseDemand.Clone()
$narrow.budgetMin = 1000
$narrow.budgetMax = 5000
$narrow.guardianConsent = @{ confirmed = $true; policyVersion = "v1.0"; channel = "APP" }
$updated = InvokeJson "Put" "$Api/v1/demands/$demandNo" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $narrow
Check "F1 档案更新生成新版本" ($updated.data.version -eq 2) ("实际 version=$($updated.data.version)")

$narrowRejected = $false
$relaxInfo = $null
try {
    InvokeJson "Post" "$Api/v1/matches" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{ demandNo = $demandNo; limit = 5 } | Out-Null
} catch {
    $stream = $_.Exception.Response.GetResponseStream()
    $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
    $body = $reader.ReadToEnd() | ConvertFrom-Json
    if ($body.code -eq 42201) { $narrowRejected = $true; $relaxInfo = $body }
}
Check "F2 预算内无教师返回 409 INSUFFICIENT_TEACHERS" $narrowRejected "期望 409/42201"
Check "F3 响应含 insufficientReason" ($relaxInfo -and $relaxInfo.insufficientReason) ($relaxInfo | ConvertTo-Json -Depth 5)
$relaxableCount = 0
if ($relaxInfo -and $relaxInfo.relaxable) { $relaxableCount = @($relaxInfo.relaxable).Count }
Check "F4 relaxable 至少一项且 estimatedNewCandidates>=1" ($relaxableCount -ge 1 -and ($relaxInfo.relaxable | Where-Object { $_.estimatedNewCandidates -ge 1 })) ($relaxInfo.relaxable | ConvertTo-Json -Depth 4)

$relaxed = InvokeJson "Post" "$Api/v1/matches" ($guardian.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) @{
    demandNo = $demandNo
    limit = 5
    relaxOverrides = @{ budgetMax = 50000 }
}
$relaxedCount = @($relaxed.data.candidates).Count
Check "F5 按建议放宽后重匹配返回 >=3 位" ($relaxed.code -eq 0 -and $relaxedCount -ge 3) ("实际 $($relaxedCount) 位")
$rows = MysqlQuery "SELECT COUNT(*) FROM demand_profile WHERE demand_no='$demandNo';"
$activeRows = MysqlQuery "SELECT COUNT(*) FROM demand_profile WHERE demand_no='$demandNo' AND active=1;"
Check "F6 放宽未改写档案版本（2 行、active=1 仅一行）" ("$rows" -eq "2" -and "$activeRows" -eq "1") ("rows=$rows active=$activeRows")

# ---------- 场景 G：审计与快照落库 ----------
$auditRows = MysqlQuery "SELECT COUNT(*) FROM audit_log WHERE action='MATCH_CREATED';"
Check "G1 每次匹配留痕 audit_log(MATCH_CREATED)" ([int]$auditRows -ge 3) ("实际 $auditRows 条")
$matchRows = MysqlQuery "SELECT COUNT(*) FROM match_result WHERE match_no='$matchNo';"
Check "G2 match_result 快照按候选落库" ([int]$matchRows -eq $cands.Count) ("matchNo=$matchNo 实际 $matchRows 行")

Write-Host ""
Write-Host ("=== 结果: {0} 通过 / {1} 失败 ===" -f $script:pass, $script:fail)
if ($script:fail -gt 0) { exit 1 }
