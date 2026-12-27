#Requires -Version 7
# Fails if automation APIs appear in Android sources. NativeGuide never taps for the user.
param([string]$Root = (Join-Path $PSScriptRoot '..' 'android'))
$ErrorActionPreference = 'Stop'

if (-not (Test-Path $Root)) { Write-Host "no-automation-check: path not found: $Root"; exit 2 }
$Root = (Resolve-Path $Root).Path

# Generated output is skipped, judged by the path relative to -Root only.
$files = @(Get-ChildItem -Path $Root -Recurse -File -Include *.kt, *.kts, *.java, *.xml |
    Where-Object {
        $rel = [IO.Path]::GetRelativePath($Root, $_.FullName)
        $rel -notmatch '(^|[\\/])(build|\.gradle)[\\/]'
    })

if ($files.Count -eq 0) { Write-Host "no-automation-check: no source files found under $Root"; exit 2 }

$pattern = '\b(performAction|dispatchGesture|performGlobalAction)\b'
$hits = @($files | Select-String -Pattern $pattern -CaseSensitive)
foreach ($hit in $hits) { Write-Host "$($hit.Path):$($hit.LineNumber)" }

if ($hits.Count -gt 0) {
    Write-Host "no-automation-check: FAILED ($($hits.Count) hit(s))"
    exit 1
}
Write-Host "no-automation-check: OK ($($files.Count) files)"
exit 0
