$ErrorActionPreference = 'Stop'
# Offline tests of header-only native stages (host MSVC). Each run keeps its own output directory.
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\Installer\vswhere.exe'
$vs = & $vswhere -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (-not $vs) { throw 'MSVC (VC.Tools.x86.x64) not installed' }
$vcvars = Join-Path $vs 'VC\Auxiliary\Build\vcvars64.bat'
$out = Join-Path $env:TEMP ('jiege_native_tests-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $out | Out-Null
Write-Host "Native test output: $out"
$failures = [Collections.Generic.List[string]]::new()
foreach ($name in @('FxBlueOfflineTest', 'SoftLightRoutesOfflineTest', 'team2_capture_output_test')) {
    $source = Join-Path $PSScriptRoot "$name.cpp"
    $exe = Join-Path $out "$name.exe"
    cmd /d /c "`"$vcvars`" >nul && cl /nologo /utf-8 /std:c++17 /O2 /EHsc /W4 /D_CRT_SECURE_NO_WARNINGS /Fo`"$out\\`" /Fe`"$exe`" `"$source`""
    if ($LASTEXITCODE -ne 0) { throw "$name compile failed" }
    & $exe
    if ($LASTEXITCODE -ne 0) { $failures.Add("$name (exit $LASTEXITCODE)") }
}
if ($failures.Count) { throw "Native fixture failures: $($failures -join '; ')" }
