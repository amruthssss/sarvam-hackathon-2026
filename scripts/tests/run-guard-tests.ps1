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

# no-automation-check: spacing and method-reference variants must fail
$tmpA = Join-Path ([IO.Path]::GetTempPath()) ("ng-auto-" + [Guid]::NewGuid().ToString('N'))
try {
    $nested = Join-Path $tmpA 'build' 'proj'
    New-Item -ItemType Directory $nested -Force | Out-Null
    Set-Content (Join-Path $nested 'Spaced.kt') 'fun f(n: Any) { n.performAction (1) }'
    & pwsh -NoProfile -File (Join-Path $scripts 'no-automation-check.ps1') -Root $nested *> $null
    Assert-Case 'automation: spaced call under a build/ parent exits 1' ($LASTEXITCODE -eq 1)
    Set-Content (Join-Path $nested 'Spaced.kt') 'val r = Node::dispatchGesture'
    & pwsh -NoProfile -File (Join-Path $scripts 'no-automation-check.ps1') -Root $nested *> $null
    Assert-Case 'automation: method reference exits 1' ($LASTEXITCODE -eq 1)
    $empty = Join-Path $tmpA 'empty'
    New-Item -ItemType Directory $empty | Out-Null
    & pwsh -NoProfile -File (Join-Path $scripts 'no-automation-check.ps1') -Root $empty *> $null
    Assert-Case 'automation: zero files scanned is a failure' ($LASTEXITCODE -ne 0)
}
finally {
    Remove-Item -Recurse -Force $tmpA
}

# .gitignore: secrets and signing files are ignored
foreach ($p in 'backend/.env', 'backend/.env.local', 'android/local.properties', 'android/app/release.jks',
               'android/keystore.properties', 'cert.p12', 'key.pem', 'android/secrets.properties') {
    git -C $root check-ignore -q --no-index $p
    Assert-Case "gitignore covers $p" ($LASTEXITCODE -eq 0)
}
git -C $root check-ignore -q --no-index 'backend/.env.example'
Assert-Case 'gitignore keeps backend/.env.example tracked' ($LASTEXITCODE -ne 0)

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

    function Test-Scan([string]$Name, [string]$File, [string]$Content, [int]$Expect) {
        Get-ChildItem $tmp -File -Force | Remove-Item -Force
        git -C $tmp rm -q -r --cached . 2>$null | Out-Null
        Set-Content -Path (Join-Path $tmp $File) -Value $Content
        git -C $tmp add -A
        & pwsh -NoProfile -File (Join-Path $scripts 'secret-scan.ps1') -Root $tmp *> $null
        $ok = if ($Expect -eq 0) { $LASTEXITCODE -eq 0 } else { $LASTEXITCODE -eq 1 }
        Assert-Case $Name $ok
    }
    $v = 'abcd' + '1234efgh5678'
    Test-Scan 'lowercase settings field is not flagged' 'config.py' "s = Settings(demo_token=`"test-token`")`nsarvam_api_key=None" 0
    Test-Scan 'empty names on consecutive lines are not flagged' 'README.md' "SARVAM_API_KEY=`nDEMO_TOKEN=`n" 0
    Test-Scan 'env-var read in code is not flagged' 'app.py' 'k = os.environ["SARVAM_API_KEY"]' 0
    Test-Scan 'header built from settings is not flagged' 'http.py' 'h = {"api-subscription-key": settings.sarvam_api_key.get_secret_value()}' 0
    Test-Scan 'real value in .env.example is flagged' '.env.example' "SARVAM_API_KEY=$v" 1
    Test-Scan 'JSON form is flagged' 'cfg.json' "{`"SARVAM_API_KEY`": `"$v`"}" 1
    Test-Scan 'YAML form is flagged' 'cfg.yaml' "DEMO_TOKEN: $v" 1
    Test-Scan 'curl header is flagged' 'call.sh' ("curl -H `"api-subscription-key: " + $v + $v + "`"") 1

    # staged content counts even if the working copy was cleaned afterwards
    Get-ChildItem $tmp -File -Force | Remove-Item -Force
    git -C $tmp rm -q -r --cached . 2>$null | Out-Null
    Set-Content -Path (Join-Path $tmp 'later.txt') -Value "SARVAM_API_KEY=$v"
    git -C $tmp add -A
    Set-Content -Path (Join-Path $tmp 'later.txt') -Value 'nothing here'
    & pwsh -NoProfile -File (Join-Path $scripts 'secret-scan.ps1') -Root $tmp *> $null
    Assert-Case 'staged secret is flagged even when the working copy is clean' ($LASTEXITCODE -eq 1)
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
