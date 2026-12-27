#Requires -Version 7
# Fails if a likely secret is in a tracked (or staged) file. Prints file names only, never matched text.
param([string]$Root = (Join-Path $PSScriptRoot '..'))
$ErrorActionPreference = 'Stop'

$Root = (Resolve-Path $Root).Path
$files = @(git -C $Root ls-files --cached)
if ($LASTEXITCODE -ne 0) { Write-Host 'secret-scan: not a git repository'; exit 2 }

$assignment = '(SARVAM_API_KEY|DEMO_TOKEN)\s*=\s*["'']?[A-Za-z0-9_\-\.]{4,}'
$header = 'api-subscription-key["'']?\s*[:=,]\s*["''][^"'']{20,}["'']'
$flagged = [System.Collections.Generic.List[string]]::new()

foreach ($rel in $files) {
    $path = Join-Path $Root $rel
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
    $name = Split-Path $rel -Leaf
    $text = Get-Content -LiteralPath $path -Raw -ErrorAction SilentlyContinue
    if ($null -eq $text) { continue }
    $bad = $false
    if ($name -ne '.env.example' -and $text -match $assignment) { $bad = $true }
    if ($text -match $header) { $bad = $true }
    if ($bad) { $flagged.Add($rel) }
}

foreach ($f in $flagged) { Write-Host "possible secret in: $f" }
if ($flagged.Count -gt 0) {
    Write-Host "secret-scan: FAILED ($($flagged.Count) file(s))"
    exit 1
}
Write-Host "secret-scan: OK ($($files.Count) tracked files)"
exit 0
