#Requires -Version 7
# Android gate: core tests, debug build, lint, automation guard, secret scan. Exit 0 only if all pass.
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..')
$failed = @()

function Invoke-Step([string]$Name, [scriptblock]$Command) {
    Write-Host "==> $Name"
    & $Command
    if ($LASTEXITCODE -ne 0) { $script:failed += $Name; Write-Host "<== $Name FAILED" }
}

$gradlew = if ($IsWindows) { 'gradlew.bat' } else { './gradlew' }
Push-Location (Join-Path $root 'android')
try {
    Invoke-Step 'gradle :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug' {
        & (Join-Path (Get-Location) $gradlew) ':core:test' ':app:testDebugUnitTest' ':app:assembleDebug' ':app:lintDebug' --console=plain
    }
}
finally {
    Pop-Location
}
Invoke-Step 'no-automation check' { pwsh -NoProfile -File (Join-Path $PSScriptRoot 'no-automation-check.ps1') }
Invoke-Step 'secret scan' { pwsh -NoProfile -File (Join-Path $PSScriptRoot 'secret-scan.ps1') }

if ($failed.Count -gt 0) { Write-Host "check-android: FAILED: $($failed -join ', ')"; exit 1 }
Write-Host 'check-android: OK'
exit 0
