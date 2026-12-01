$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$contracts = Join-Path $root "specs/001-baseline-platform-spec/contracts"
$backend = Join-Path $root "backend"

if (-not (Test-Path $contracts)) {
    Write-Error "契约目录不存在: $contracts"
    exit 2
}

$mvn = Get-Command mvn -ErrorAction SilentlyContinue
if (-not $mvn) {
    Write-Error "未找到 mvn，请先安装 Maven 并加入 PATH"
    exit 2
}

Write-Host ">>> 契约校验：解析 $contracts/*.yaml，检测未声明组件/字段引用"
& mvn -q -f (Join-Path $backend "pom.xml") -pl platform-api -am test -Dtest=ContractSchemaTest "-DfailIfNoTests=false" "-Dsurefire.failIfNoSpecifiedTests=false"
$code = $LASTEXITCODE
if ($code -ne 0) {
    Write-Host "契约校验失败，退出码 $code"
    exit $code
}

Write-Host "契约校验通过"
exit 0
