#Requires -Version 7
# Backend gate: lint, format, types, tests with coverage, secret scan. Exit 0 only if all pass.
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..')
$failed = @()

function Invoke-Step([string]$Name, [scriptblock]$Command) {
    Write-Host "==> $Name"
    & $Command
    if ($LASTEXITCODE -ne 0) { $script:failed += $Name; Write-Host "<== $Name FAILED" }
}

Push-Location (Join-Path $root 'backend')
try {
    Invoke-Step 'ruff check' { uv run ruff check }
    Invoke-Step 'ruff format --check' { uv run ruff format --check }
    Invoke-Step 'mypy --strict src' { uv run mypy src }
    Invoke-Step 'pytest with coverage' { uv run pytest --cov=nativeguide --cov-report=term-missing }
    Invoke-Step 'coverage gate: domain + services >= 85%' {
        uv run pytest --cov=nativeguide.domain --cov=nativeguide.services --cov-fail-under=85 -q
    }
}
finally {
    Pop-Location
}
Invoke-Step 'secret scan' { pwsh -NoProfile -File (Join-Path $PSScriptRoot 'secret-scan.ps1') }

if ($failed.Count -gt 0) { Write-Host "check-backend: FAILED: $($failed -join ', ')"; exit 1 }
Write-Host 'check-backend: OK'
exit 0
