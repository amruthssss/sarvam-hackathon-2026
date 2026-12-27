#Requires -Version 7
# Fails if a likely secret is in a file staged or tracked by git. Reads the staged (index) content,
# so a secret that is staged but removed from the working copy is still caught.
# Prints file names only, never matched text.
param([string]$Root = (Join-Path $PSScriptRoot '..'))
$ErrorActionPreference = 'Stop'

$Root = (Resolve-Path $Root).Path
$files = @(git -C $Root ls-files --cached)
if ($LASTEXITCODE -ne 0) { Write-Host 'secret-scan: not a git repository'; exit 2 }

# Case-sensitive. A value must start on the same line as the name: NAME=value, NAME: value,
# "NAME": "value". Empty values, lowercase config fields and env-var reads do not match.
$patterns = @(
    '(SARVAM_API_KEY|DEMO_TOKEN)["'']?[ \t]*[:=][ \t]*["'']?[A-Za-z0-9_\-\.]{4,}',
    'api-subscription-key["'']?[ \t]*[:=,][ \t]*["'']?[A-Za-z0-9_\-]{20,}'
)
$flagged = [System.Collections.Generic.List[string]]::new()

foreach ($rel in $files) {
    $text = (git -C $Root show ":$rel" 2>$null) -join "`n"
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrEmpty($text)) { continue }
    if ($text.Contains([char]0)) { continue }  # binary
    foreach ($p in $patterns) {
        if ($text -cmatch $p) { $flagged.Add($rel); break }
    }
}

foreach ($f in $flagged) { Write-Host "possible secret in: $f" }
if ($flagged.Count -gt 0) {
    Write-Host "secret-scan: FAILED ($($flagged.Count) file(s))"
    exit 1
}
Write-Host "secret-scan: OK ($($files.Count) tracked files)"
exit 0
