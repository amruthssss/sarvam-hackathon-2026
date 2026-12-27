#Requires -Version 7
# Tests for the guard scripts. Exit 0 when every case passes.
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..' '..')
$scripts = Join-Path $root 'scripts'
$failures = 0

function Assert-Case([string]$Name, [bool]$Ok) {
    if ($Ok) { Write-Host "PASS $Name" } else { Write-Host "FAIL $Name"; $script:failures++ }
}

# no-automation-check: fixture with a violation must fail
$out = & pwsh -NoProfile -File (Join-Path $scripts 'no-automation-check.ps1') -Root (Join-Path $scripts 'tests/fixtures/automation_violation') 2>&1
Assert-Case 'automation fixture exits 1' ($LASTEXITCODE -eq 1)
Assert-Case 'automation output names the file and line' (($out -join "`n") -match 'Bad\.kt:4')

# no-automation-check: android/ must pass
& pwsh -NoProfile -File (Join-Path $scripts 'no-automation-check.ps1') -Root (Join-Path $root 'android') *> $null
Assert-Case 'android tree exits 0' ($LASTEXITCODE -eq 0)

# secret-scan: a throwaway git repo with a tracked secret must fail without echoing it
$tmp = Join-Path ([IO.Path]::GetTempPath()) ("ng-secret-" + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory $tmp | Out-Null
try {
    git -C $tmp init -q
    $fake = 'FAKEVALUE' + 'x9y8z7w6'
    Set-Content -Path (Join-Path $tmp 'config.txt') -Value "SARVAM_API_KEY=$fake"
    Set-Content -Path (Join-Path $tmp '.env.example') -Value "SARVAM_API_KEY=`nDEMO_TOKEN="
    git -C $tmp add -A
    $out = & pwsh -NoProfile -File (Join-Path $scripts 'secret-scan.ps1') -Root $tmp 2>&1
    $text = $out -join "`n"
    Assert-Case 'secret repo exits 1' ($LASTEXITCODE -eq 1)
    Assert-Case 'secret output names the file' ($text -match 'config\.txt')
    Assert-Case 'secret output never echoes the value' (-not ($text -match $fake))
    Assert-Case 'empty .env.example is not flagged' (-not ($text -match '\.env\.example'))

    $hdr = 'api-subscription-key' + '": "' + ('A' * 24) + '"'
    Set-Content -Path (Join-Path $tmp 'config.txt') -Value "headers = {`"$hdr}"
    git -C $tmp add -A
    & pwsh -NoProfile -File (Join-Path $scripts 'secret-scan.ps1') -Root $tmp *> $null
    Assert-Case 'quoted header literal exits 1' ($LASTEXITCODE -eq 1)

    Set-Content -Path (Join-Path $tmp 'config.txt') -Value 'key = os.environ["SARVAM_API_KEY"]'
    git -C $tmp add -A
    & pwsh -NoProfile -File (Join-Path $scripts 'secret-scan.ps1') -Root $tmp *> $null
    Assert-Case 'clean repo exits 0' ($LASTEXITCODE -eq 0)
}
finally {
    Remove-Item -Recurse -Force $tmp
}

# secret-scan: this repository must be clean
& pwsh -NoProfile -File (Join-Path $scripts 'secret-scan.ps1') *> $null
Assert-Case 'this repository is clean' ($LASTEXITCODE -eq 0)

if ($failures -gt 0) { Write-Host "$failures guard test(s) failed"; exit 1 }
Write-Host 'all guard tests passed'
exit 0
