$ErrorActionPreference = "Continue"
$Api = "http://127.0.0.1:8080"
$Es = "http://127.0.0.1:9200"
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}
function Sql($q) { python "$PSScriptRoot/mysql-query.py" ds_domain $q 2>&1 }

$ops = Invoke-RestMethod -Method Post -Uri "$Api/v1/auth/token" -ContentType "application/json" `
    -Body '{"username":"ops-dev","role":"OPS"}'
$OpsAuth = @{ Authorization = "Bearer " + $ops.token }

$teachers = @(
    @{ u = "seed-bball-3"; subject = "BASKETBALL"; grade = "JUNIOR"; price = 24000; online = 0; radius = 10000; lat = 39.9085; lon = 116.4105; day = 3; s = "18:00"; e = "20:00"; name = "篮球·刘洋"; credit = 700 },
    @{ u = "seed-piano-3"; subject = "PIANO"; grade = "PRIMARY"; price = 22000; online = 1; radius = 10000; lat = 39.9042; lon = 116.4074; day = 2; s = "19:00"; e = "20:00"; name = "钢琴·吴悦"; credit = 730 },
    @{ u = "seed-code-3"; subject = "CODING"; grade = "SENIOR"; price = 30000; online = 1; radius = 10000; lat = 39.9042; lon = 116.4074; day = 6; s = "14:00"; e = "16:00"; name = "编程·郑凯"; credit = 710 }
)

foreach ($tc in $teachers) {
    $tk = Invoke-RestMethod -Method Post -Uri "$Api/v1/auth/token" -ContentType "application/json" `
        -Body (ConvertTo-Json @{ username = $tc.u; role = "TEACHER" })
    $TAuth = @{ Authorization = "Bearer " + $tk.token; "Idempotency-Key" = [guid]::NewGuid().ToString() }
    $cert = '{"realNameRef":"PR-' + $tc.u + '","certificates":[{"type":"TEACHER_QUALIFICATION","certNo":"CQ-' + $tc.u + '","issuedAt":"2019-01-01","expireAt":"2031-01-01"}],"education":"本科","teachYears":5}'
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($cert)
    $app = Invoke-RestMethod -Method Post -Uri "$Api/v1/teacher/applications" -Headers $TAuth -ContentType "application/json; charset=utf-8" -Body $bytes
    $appNo = $app.data.applicationNo
    $tno = (Invoke-RestMethod -Uri "$Api/v1/teacher/profile" -Headers @{ Authorization = "Bearer " + $tk.token }).data.teacherNo

    $avail = "JSON_ARRAY(JSON_OBJECT('dayOfWeek',$($tc.day),'startTime','$($tc.s)','endTime','$($tc.e)'))"
    $update = "UPDATE teacher SET display_name='$($tc.name)', subject_codes=JSON_ARRAY('$($tc.subject)'), grade_band='$($tc.grade)', price_per_lesson=$($tc.price), online_enabled=$($tc.online), radius_m=$($tc.radius), credit_score=$($tc.credit), availability=$avail, base_location=ST_SRID(Point($($tc.lon), $($tc.lat)), 4326) WHERE teacher_no='$tno';"
    Sql $update | Out-Null

    Invoke-RestMethod -Method Post -Uri "$Api/v1/ops/verify/applications/$appNo/approve" -Headers $OpsAuth -ContentType "application/json" -Body '{}' | Out-Null
    Write-Host ("[OK] {0} ({1}) -> {2}" -f $tc.name, $tc.subject, $tno)
}

Invoke-RestMethod -Method Post -Uri "$Es/teacher_index/_refresh" | Out-Null
Write-Host "已刷新 ES 索引"
