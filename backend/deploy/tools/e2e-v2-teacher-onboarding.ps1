﻿# quickstart V2 教师入驻审核前置：端到端验收脚本
# 前置：Compose 栈五容器 healthy；platform-bootstrap 已在 127.0.0.1:8080 启动
# 用法：powershell -File e2e-v2-teacher-onboarding.ps1 [-DockerExe "D:\Workbeach\Docker\resources\bin\docker.exe"]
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

function Token($username, $role) {
    $body = @{ username = $username; role = $role }
    $r = InvokeJson "Post" "$Api/v1/auth/token" @{} $body
    return @{ token = $r.token; auth = @{ Authorization = "Bearer " + $r.token } }
}

function EsDoc($teacherNo) {
    try {
        $r = Invoke-RestMethod -Uri "$Es/teacher_index/_doc/$teacherNo" -Method Get
        return @{ found = $r.found; source = $r._source }
    } catch {
        return @{ found = $false }
    }
}

function MysqlQuery($sql) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $out = & $DockerExe exec dianshi-mysql mysql -uroot -proot_dev ds_domain -N -e $sql 2>&1 |
        Where-Object { "$_" -notmatch "Using a password" }
    $ErrorActionPreference = $prev
    return $out
}

# PS5 默认按 GBK 发送字符串 body，中文会变成非法 UTF-8；统一转 UTF-8 字节。
# 用 -InputObject 避免管道枚举把哈希表包成 JSON 数组；
# 用前置逗号 , 防止 PowerShell 把 byte[] 展开为逐字节（展开后 body 会变成 "123 34 ..." 字符串）。
function Json($obj) {
    $text = ConvertTo-Json -InputObject $obj -Depth 5
    , [System.Text.Encoding]::UTF8.GetBytes($text)
}

function InvokeJson($method, $uri, $headers, $bodyObj) {
    $bytes = [byte[]] (Json $bodyObj)
    Invoke-RestMethod -Method $method -Uri $uri -Headers $headers `
        -ContentType "application/json; charset=utf-8" -Body $bytes
}

Write-Host "=== V2 教师入驻审核前置 E2E ==="
$stamp = Get-Date -Format "yyyyMMddHHmmss"

# ---------- 场景 A：审核中教师不可被检索 ----------
$ta = Token "e2e-teacher-a-$stamp" "TEACHER"

$certs = @(
    @{ type = "TEACHER_QUALIFICATION"; certNo = "CQ-$stamp-01"; issuedAt = "2020-07-01"; expireAt = "2030-07-01" }
)
$submitBody = @{
    realNameRef = "PR-E2E-$stamp"
    certificates = $certs
    education = "本科·数学与应用数学"
    teachYears = 5
}
$idemA = [guid]::NewGuid().ToString()
$headersA = $ta.auth + @{ "Idempotency-Key" = $idemA }

$app1 = InvokeJson "Post" "$Api/v1/teacher/applications" $headersA $submitBody
Check "A1 提交入驻返回 PENDING" ($app1.code -eq 0 -and $app1.data.status -eq "PENDING") ($app1 | ConvertTo-Json -Depth 4)

$app2 = InvokeJson "Post" "$Api/v1/teacher/applications" $headersA $submitBody
Check "A2 幂等重放返回同一申请单" ($app2.data.applicationNo -eq $app1.data.applicationNo) ($app2 | ConvertTo-Json -Depth 4)

$profileA = Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $ta.auth
$teacherNoA = $profileA.data.teacherNo
Check "A3 教师档案存在且 verifyStatus=PENDING" ($profileA.data.verifyStatus -eq "PENDING") ($profileA | ConvertTo-Json -Depth 4)

# PENDING 教师改价必须 409
$putBody = @{
    styleTags = @("耐心", "启发式")
    availability = @(@{ dayOfWeek = 6; startTime = "09:00"; endTime = "12:00" })
    unitPrice = 20000
    onlineEnabled = $true
    radiusMeters = 5000
}
$putRejected = $false
try {
    InvokeJson "Put" "$Api/v1/teacher/profile" ($ta.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $putBody | Out-Null
} catch {
    if ($_.Exception.Response.StatusCode.value__ -eq 409) { $putRejected = $true }
}
Check "A4 未通过审核教师改价返回 409" $putRejected "期望 409 实际通过"

$before = EsDoc $teacherNoA
Check "A5 审核中教师不在 ES 索引（不可匹配）" (-not $before.found) "期望 found=false 实际 found=true"

# ---------- 场景 B：审核通过后可被检索 ----------
$ops = Token "e2e-ops-$stamp" "OPS"
$approved = InvokeJson "Post" "$Api/v1/ops/verify/applications/$($app1.data.applicationNo)/approve" $ops.auth @{}
Check "B1 运营审核通过" ($approved.data.status -eq "APPROVED") ($approved | ConvertTo-Json -Depth 4)

Start-Sleep -Seconds 2
$after = EsDoc $teacherNoA
Check "B2 审核通过后 ES 可检索到该教师" ($after.found -and $after.source.teacherNo -eq $teacherNoA) ("found={0}" -f $after.found)

$profileA2 = Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $ta.auth
Check "B3 通过后档案可见信用分与费率档位" ($null -ne $profileA2.data.creditScore -and $null -ne $profileA2.data.feeTier) ($profileA2 | ConvertTo-Json -Depth 4)

# ---------- 场景 C：驳回 → 原因可见 → 重新提交回到 PENDING ----------
$tc = Token "e2e-teacher-c-$stamp" "TEACHER"
$submitC = @{
    realNameRef = "PR-E2E-C-$stamp"
    certificates = @(@{ type = "DEGREE"; certNo = "DG-$stamp-01"; issuedAt = "2019-07-01" })
    education = "硕士·英语"
    teachYears = 2
}
$appC = InvokeJson "Post" "$Api/v1/teacher/applications" ($tc.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $submitC

$rejectBody = @{ reasons = @("资质证书编号无法核验", "教龄材料不完整") }
$rejected = InvokeJson "Post" "$Api/v1/ops/verify/applications/$($appC.data.applicationNo)/reject" ($ops.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $rejectBody
Check "C1 驳回后状态 REJECTED" ($rejected.data.status -eq "REJECTED") ($rejected | ConvertTo-Json -Depth 4)
Check "C2 教师端可见驳回原因非空" ($rejected.data.rejectReasons.Count -ge 2) ($rejected.data.rejectReasons | ConvertTo-Json)

$appC2 = InvokeJson "Post" "$Api/v1/teacher/applications" ($tc.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $submitC
Check "C3 重新提交后状态回到 PENDING" ($appC2.data.status -eq "PENDING") ($appC2 | ConvertTo-Json -Depth 4)

# ---------- 场景 D：资质过期后从检索结果消失 ----------
$tb = Token "e2e-teacher-b-$stamp" "TEACHER"
$submitB = @{
    realNameRef = "PR-E2E-B-$stamp"
    certificates = @(@{ type = "TEACHER_QUALIFICATION"; certNo = "CQ-$stamp-02"; issuedAt = "2021-03-01"; expireAt = "2031-03-01" })
    education = "本科·物理"
    teachYears = 3
}
$appB = InvokeJson "Post" "$Api/v1/teacher/applications" ($tb.auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) $submitB
InvokeJson "Post" "$Api/v1/ops/verify/applications/$($appB.data.applicationNo)/approve" $ops.auth @{} | Out-Null
Start-Sleep -Seconds 2
$profileB = Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $tb.auth
$teacherNoB = $profileB.data.teacherNo

$yesterday = (Get-Date).AddDays(-1).ToString("yyyy-MM-dd")
MysqlQuery "UPDATE teacher SET cert_expire_at='$yesterday' WHERE teacher_no='$teacherNoB';" | Out-Null
Write-Host ("D1 已将 {0} 的 cert_expire_at 置为 {1}，等待到期扫描（≤70s）..." -f $teacherNoB, $yesterday)

$expiredSeen = $false
$esRemoved = $false
for ($i = 0; $i -lt 14; $i++) {
    Start-Sleep -Seconds 5
    $p = Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers $tb.auth
    if ($p.data.verifyStatus -eq "EXPIRED") { $expiredSeen = $true }
    if (-not (EsDoc $teacherNoB).found) { $esRemoved = $true }
    if ($expiredSeen -and $esRemoved) { break }
}
Check "D2 到期扫描将教师推进为 EXPIRED" $expiredSeen "70s 内未见 EXPIRED"
Check "D3 EXPIRED 后 ES 检索零命中" $esRemoved "70s 内 ES 文档仍存在"

# ---------- 场景 E：审计留痕 ----------
$auditRows = MysqlQuery "SELECT action, reason FROM audit_log WHERE action IN ('TEACHER_VERIFY_APPROVE','TEACHER_VERIFY_REJECT') ORDER BY id DESC LIMIT 6;"
$hasReject = ($auditRows -match "TEACHER_VERIFY_REJECT").Count -ge 1
$rejectRow = ($auditRows | Where-Object { $_ -match "TEACHER_VERIFY_REJECT" } | Select-Object -First 1)
$hasReason = $rejectRow -and $rejectRow -notmatch "\tNULL"
Check "E1 审核动作落 audit_log 且驳回原因非空" $hasReject ($auditRows | Out-String)

Write-Host ""
Write-Host ("=== 结果: {0} 通过 / {1} 失败 ===" -f $script:pass, $script:fail)
if ($script:fail -gt 0) { exit 1 }
