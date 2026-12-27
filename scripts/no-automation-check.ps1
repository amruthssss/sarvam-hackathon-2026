#Requires -Version 7
# Fails if automation APIs appear in Android sources. NativeGuide never taps for the user.
param([string]$Root = (Join-Path $PSScriptRoot '..' 'android'))
$ErrorActionPreference = 'Stop'

if (-not (Test-Path $Root)) { Write-Host "no-automation-check: path not found: $Root"; exit 2 }

$pattern = 'performAction\(|dispatchGesture\(|performGlobalAction\('
$files = Get-ChildItem -Path $Root -Recurse -File -Include *.kt, *.java, *.xml |
    Where-Object { $_.FullName -notmatch '[\\/](build|\.gradle)[\\/]' }

$hits = @($files | Select-String -Pattern $pattern)
foreach ($hit in $hits) { Write-Host "$($hit.Path):$($hit.LineNumber)" }

if ($hits.Count -gt 0) {
    Write-Host "no-automation-check: FAILED ($($hits.Count) hit(s))"
    exit 1
}
Write-Host 'no-automation-check: OK'
exit 0
