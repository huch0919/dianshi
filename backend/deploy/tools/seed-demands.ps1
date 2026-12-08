$ErrorActionPreference = "Stop"
$Api = "http://127.0.0.1:8080"

$t = Invoke-RestMethod -Method Post -Uri "$Api/v1/auth/token" -ContentType "application/json" `
    -Body '{"username":"guardian-dev","role":"GUARDIAN"}'
$Auth = @{ Authorization = "Bearer " + $t.token }
Write-Host "guardian-dev token OK"

function CreateDemand($body) {
    $bytes = [System.Text.Encoding]::UTF8.GetBytes((ConvertTo-Json $body -Depth 8))
    return Invoke-RestMethod -Method Post -Uri "$Api/v1/demands" `
        -Headers ($Auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) `
        -ContentType "application/json; charset=utf-8" -Body $bytes
}

$demandBytes = [scriptblock] { }

$demandBytes = $null

$kids = @(
    @{
        studentNo = "小花"; gradeBand = "PRIMARY"; weakSubjects = @("ART"); personalityTags = @("活泼","鼓励型")
        learningGoal = "培养绘画兴趣与审美"; budgetMin = 12000; budgetMax = 24000
        timeSlots = @(@{ dayOfWeek = 6; startTime = "09:00"; endTime = "11:00" })
        mode = "OFFLINE"; locationHint = "39.9042,116.4074"
        guardianConsent = @{ confirmed = $true; policyVersion = "v1.0"; channel = "APP" }
    },
    @{
        studentNo = "阿杰"; gradeBand = "JUNIOR"; weakSubjects = @("BASKETBALL"); personalityTags = @("耐心")
        learningGoal = "提升篮球体能与团队配合"; budgetMin = 15000; budgetMax = 30000
        timeSlots = @(@{ dayOfWeek = 3; startTime = "18:00"; endTime = "20:00" }, @{ dayOfWeek = 7; startTime = "10:00"; endTime = "12:00" })
        mode = "OFFLINE"; locationHint = "39.9080,116.4100"
        guardianConsent = @{ confirmed = $true; policyVersion = "v1.0"; channel = "WEB" }
    },
    @{
        studentNo = "朵朵"; gradeBand = "PRIMARY"; weakSubjects = @("PIANO"); personalityTags = @("严格","启发式")
        learningGoal = "钢琴入门与乐感启蒙"; budgetMin = 18000; budgetMax = 28000
        timeSlots = @(@{ dayOfWeek = 2; startTime = "19:00"; endTime = "20:00" }, @{ dayOfWeek = 5; startTime = "19:00"; endTime = "20:00" })
        mode = "ONLINE"; guardianConsent = @{ confirmed = $true; policyVersion = "v1.0"; channel = "OFFLINE" }
    },
    @{
        studentNo = "小宇"; gradeBand = "SENIOR"; weakSubjects = @("CODING"); personalityTags = @("启发式")
        learningGoal = "青少年编程与逻辑训练"; budgetMin = 20000; budgetMax = 40000
        timeSlots = @(@{ dayOfWeek = 6; startTime = "14:00"; endTime = "16:00" })
        mode = "EITHER"
    }
)

$results = @()
foreach ($k in $kids) {
    try {
        $d = (CreateDemand $k).data
        $results += [pscustomobject]@{ 学生 = $k.studentNo; demandNo = $d.demandNo; v = $d.version; 未成年 = $d.minorFlag; 授权 = $d.consentStatus }
        Write-Host ("[OK] {0} -> {1} v{2} minor={3} consent={4}" -f $k.studentNo, $d.demandNo, $d.version, $d.minorFlag, $d.consentStatus)
    } catch {
        $resp = $_.Exception.Response
        $sr = New-Object System.IO.StreamReader($resp.GetResponseStream())
        Write-Host ("[FAIL] {0} :: {1} {2}" -f $k.studentNo, [int]$resp.StatusCode, $sr.ReadToEnd())
    }
}

Write-Host ""
Write-Host "=== 建档结果 ==="
$results | Format-Table -AutoSize
