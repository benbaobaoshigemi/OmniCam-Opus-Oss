# Keep a stable ASCII path for Gradle; refuse to build an unrelated checkout.
param([Parameter(ValueFromRemainingArguments = $true)][string[]] $GradleArgs)
$ErrorActionPreference = 'Stop'
$drive = 'O'
$driveRoot = "${drive}:\"
$project = [IO.Path]::GetFullPath($PSScriptRoot).TrimEnd('\')

function Get-GradleDriveTarget {
    foreach ($line in (subst)) {
        if ($line -match '^([A-Z]):\\: => (.+)$' -and $Matches[1] -eq $drive) {
            return [IO.Path]::GetFullPath($Matches[2]).TrimEnd('\')
        }
    }
}

if (-not (Test-Path -LiteralPath $driveRoot)) {
    subst "${drive}:" $project
    # Another invocation may have acquired the same mapping concurrently. Always validate it below.
}
$actual = Get-GradleDriveTarget
if (-not $actual -and $project -eq "${drive}:") { $actual = $project }
if (-not [string]::Equals($actual, $project, [StringComparison]::OrdinalIgnoreCase) -or
    -not (Test-Path -LiteralPath (Join-Path $driveRoot 'gradlew.bat') -PathType Leaf)) {
    throw "$driveRoot does not point to this checkout: $project (actual: $actual)."
}
Push-Location $driveRoot
try {
    & .\gradlew.bat --no-watch-fs --console=plain @GradleArgs
    if ($LASTEXITCODE -ne 0) { throw 'Gradle build failed.' }
} finally { Pop-Location }
