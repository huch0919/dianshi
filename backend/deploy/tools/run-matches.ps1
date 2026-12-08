$ErrorActionPreference = "Continue"
$Api = "http://127.0.0.1:8080"
$OutputEncoding = [System.Text.Encoding]::UTF8
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}

$t = Invoke-RestMethod -Method Post -Uri "$Api/v1/auth/token" -ContentType "application/json" `
    -Body '{"username":"guardian-dev","role":"GUARDIAN"}'
$Auth = @{ Authorization = "Bearer " + $t.token }

$demands = @(
    @{ 学生 = "小花"; demandNo = "D20261208030942745545"; 科目 = "ART"; 学段 = "PRIMARY(线下)" },
    @{ 学生 = "阿杰"; demandNo = "D20261208030942288153"; 科目 = "BASKETBALL"; 学段 = "JUNIOR(线下)" },
    @{ 学生 = "朵朵"; demandNo = "D20261208030942232348"; 科目 = "PIANO"; 学段 = "PRIMARY(线上)" },
    @{ 学生 = "小宇"; demandNo = "D20261208030942058007"; 科目 = "CODING"; 学段 = "SENIOR(均可)" }
)

foreach ($d in $demands) {
    Write-Host ("=== {0} · {1} · {2} · {3} ===" -f $d.学生, $d.科目, $d.学段, $d.demandNo)
    $body = [System.Text.Encoding]::UTF8.GetBytes((ConvertTo-Json @{ demandNo = $d.demandNo; limit = 5 } -Depth 5))
    try {
        $r = Invoke-RestMethod -Method Post -Uri "$Api/v1/matches" `
            -Headers ($Auth + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) `
            -ContentType "application/json; charset=utf-8" -Body $body
        $cands = @($r.data.candidates)
        Write-Host ("  [OK] matchNo={0} 候选 {1} 位 weightVersion={2}" -f $r.data.matchNo, $cands.Count, $r.data.weightVersion)
        $rank = 0
        foreach ($c in $cands) {
            $rank++
            $feats = ($c.reasons | ForEach-Object { "{0}={1}" -f $_.featureCode, $_.contribution }) -join " "
            $sum = ($c.reasons | Measure-Object -Property contribution -Sum).Sum
            Write-Host ("    #{0} {1} 单价={2} 信用={3} 总分={4} (Σ={5})" -f $rank, $c.teacherNo, $c.unitPrice, $c.creditScore, $c.totalScore, $sum)
            Write-Host ("        {0}" -f $feats)
        }
    } catch {
        $resp = $_.Exception.Response
        $sr = New-Object System.IO.StreamReader($resp.GetResponseStream())
        $txt = $sr.ReadToEnd()
        $obj = $null; try { $obj = $txt | ConvertFrom-Json } catch {}
        if ($obj -and $obj.insufficientReason) {
            $relax = ($obj.relaxable | ForEach-Object { "{0}(约+{1})" -f $_.field, $_.estimatedNewCandidates }) -join ", "
            Write-Host ("  [409 INSUFFICIENT_TEACHERS] {0}" -f $obj.message)
            Write-Host ("        可放宽: {0}" -f $relax)
        } else {
            Write-Host ("  [ERR] {0}" -f $txt)
        }
    }
    Write-Host ""
}
