param([switch]$JvmOnly)
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$out = Join-Path $env:TEMP ('omnicam-offline-fixtures-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $out | Out-Null
$production = Join-Path $out 'app'
# Materialize the real Java/Kotlin outputs and resolved dependencies without APK packaging.
& (Join-Path $project 'gradle.ps1') --offline "-PomnicamAppBuildDirectory=$production" :app:writeOfflineJvmClasspath
if ($LASTEXITCODE -ne 0) { throw 'Cannot prepare offline fixture inputs' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$classpath = @()
$paths = Get-Content -Encoding UTF8 -LiteralPath (Join-Path $production 'offline-jvm-classpath.txt')
foreach ($path in $paths) {
    if ($path -match '\.aar$') {
        $archive = [IO.Compression.ZipFile]::OpenRead($path)
        try {
            foreach ($entry in $archive.Entries) {
                if ($entry.FullName -notmatch '^(classes\.jar|libs/[^/]+\.jar)$') { continue }
                $output = Join-Path $out ([Guid]::NewGuid().ToString('N') + '.jar')
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $output, $false)
                $classpath += $output
            }
        } finally { $archive.Dispose() }
    } else {
        if (-not (Test-Path -LiteralPath $path)) { throw "Missing resolved test input: $path" }
        $classpath += $path
    }
}
$compiled = Join-Path $out 'fixtures'
New-Item -ItemType Directory -Path $compiled | Out-Null
$cases = @(
    'FiltersOfflineTest',
    'LutBakerOfflineTest',
    'StoreOfflineTest',
    'MasterStylesOfflineTest',
    'MountedPayloadOfflineTest',
    'PreviewSessionOfflineTest',
    'PhotoPresetV2OfflineTest',
    'MediaTagBindingsOfflineTest',
    'ModuleSoundAssetCacheOfflineTest'
)
$shim = Join-Path $PSScriptRoot 'shim/de/robv/android/xposed/XposedHelpers.java'
$testFiles = $cases | ForEach-Object { Join-Path $PSScriptRoot ("$_.java") }
$deps = $classpath -join [IO.Path]::PathSeparator
& javac -encoding UTF-8 -d $compiled -cp $deps $shim @testFiles
if ($LASTEXITCODE -ne 0) { throw 'Offline JVM fixtures did not compile' }
$failures = [Collections.Generic.List[string]]::new()
foreach ($test in $cases) {
    $name = switch ($test) {
        'MountedPayloadOfflineTest' { 'local.jiege.hook.guard.MountedPayloadOfflineTest' }
        'PreviewSessionOfflineTest' { 'local.jiege.hook.mastercolor.PreviewSessionOfflineTest' }
        'PhotoPresetV2OfflineTest' { 'local.jiege.hook.mastercolor.PhotoPresetV2OfflineTest' }
        'MediaTagBindingsOfflineTest' { 'local.jiege.hook.gallery.MediaTagBindingsOfflineTest' }
        'ModuleSoundAssetCacheOfflineTest' { 'local.jiege.hook.common.ModuleSoundAssetCacheOfflineTest' }
        default { $test }
    }
    & java '-Dfile.encoding=UTF-8' -cp "$compiled;$deps" $name $project
    if ($LASTEXITCODE -ne 0) { $failures.Add("$name (exit $LASTEXITCODE)") }
}
if (-not $JvmOnly) {
    try { & (Join-Path $PSScriptRoot 'run_native.ps1') }
    catch { $failures.Add("native: $($_.Exception.Message)") }
}
if ($failures.Count) { throw "Offline fixture failures: $($failures -join '; ')" }
