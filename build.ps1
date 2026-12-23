$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$python = if ($env:OMNICAM_PYTHON) { $env:OMNICAM_PYTHON } else { 'python' }
$moduleDir = Join-Path $project 'module'
$prop = Get-Content -LiteralPath (Join-Path $moduleDir 'module.prop')
$versions = @($prop | Where-Object { $_ -match '^version=' })
$codes = @($prop | Where-Object { $_ -match '^versionCode=' })
if ($versions.Count -ne 1 -or $codes.Count -ne 1) { throw 'module.prop must declare one version and versionCode.' }
$versionName = $versions[0].Substring(8).Trim()
$versionCode = $codes[0].Substring(12).Trim()
$version = $versionName -replace ' ', '-'
if ($version -notmatch '^[A-Za-z0-9._-]+$' -or $versionCode -notmatch '^[0-9]+$') { throw 'Invalid module version.' }

$sdkProperties = Join-Path $project 'local.properties'
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (Test-Path -LiteralPath $sdkProperties -PathType Leaf) {
    $sdkLine = Get-Content -LiteralPath $sdkProperties | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
    if ($sdkLine) {
        $sdk = ($sdkLine -replace '^\s*sdk\.dir\s*=\s*', '').Trim().Replace('\\','\').Replace('\:',':').Replace('\ ',' ')
    }
}
if (-not $sdk -or -not (Test-Path -LiteralPath $sdk -PathType Container)) { throw 'Set ANDROID_HOME or sdk.dir.' }
$sdkTools = Get-ChildItem -LiteralPath (Join-Path $sdk 'build-tools') -Directory |
    Where-Object { (Test-Path -LiteralPath (Join-Path $_.FullName 'aapt.exe')) -and
                   (Test-Path -LiteralPath (Join-Path $_.FullName 'apksigner.bat')) } |
    Sort-Object Name -Descending | Select-Object -First 1
if (-not $sdkTools) { throw 'Install Android SDK Build Tools (aapt and apksigner) before using this release wrapper.' }

$runDir = Join-Path $env:TEMP ('omnicam-release-' + [Guid]::NewGuid().ToString('N'))
New-Item -Path $runDir -ItemType Directory | Out-Null
$appBuildDir = Join-Path $runDir 'app'
$moduleToolsDir = Join-Path $runDir 'module-tools'
& (Join-Path $project 'gradle.ps1') "-PomnicamAppBuildDirectory=$appBuildDir" "-PomnicamModuleToolsDirectory=$moduleToolsDir" :app:assembleRelease
$helper = Join-Path $moduleToolsDir 'monopan_helper'
if (-not (Test-Path -LiteralPath $helper -PathType Leaf)) { throw 'This run did not build the module-side MonoPan helper.' }

$apkDir = Join-Path $appBuildDir 'outputs/apk/release'
$meta = Get-Content -LiteralPath (Join-Path $apkDir 'output-metadata.json') -Raw | ConvertFrom-Json
$entries = @($meta.elements)
if ($meta.applicationId -cne 'local.jiege.camera' -or $meta.variantName -cne 'release' -or
    $entries.Count -ne 1 -or [string]$entries[0].versionCode -cne $versionCode -or
    $entries[0].versionName -cne $versionName) { throw 'Release metadata and module.prop do not agree.' }
$apkFile = [string]$entries[0].outputFile
if ($apkFile -cnotmatch '^[A-Za-z0-9._-]+\.apk$') { throw 'Unexpected release APK path in Gradle output metadata.' }
$built = Join-Path $apkDir $apkFile
$apks = @(Get-ChildItem -LiteralPath $apkDir -Filter '*.apk' -File)
if ($apks.Count -ne 1 -or $apks[0].Name -cne $apkFile) { throw 'Expected exactly one APK in this build.' }

$badging = & (Join-Path $sdkTools.FullName 'aapt.exe') dump badging $built
if ($LASTEXITCODE -ne 0) { throw 'aapt could not inspect this APK.' }
$expected = "package: name='local.jiege.camera' versionCode='$versionCode' versionName='$versionName'"
if (-not ($badging | Where-Object { $_ -ceq $expected -or $_.StartsWith("$expected ") })) { throw 'APK identity or version does not match module metadata.' }
& (Join-Path $sdkTools.FullName 'apksigner.bat') verify --verbose $built
if ($LASTEXITCODE -ne 0) { throw "No verified signed release APK; configure Gradle release signing. Output preserved at $built." }

$archive = Join-Path $runDir "OmniCam-$version-KSU.zip"
& $python (Join-Path $project 'tools/zip_module.py') $moduleDir $archive $built "omnicam-muse-$version.apk" 'local.jiege.camera' $versionCode $helper
if ($LASTEXITCODE -ne 0) { throw 'Module packaging failed.' }
Write-Output "Module package: $archive"
