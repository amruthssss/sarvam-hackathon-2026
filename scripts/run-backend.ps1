#Requires -Version 7
# Start the backend with uvicorn. Settings come from the environment and backend/.env.
# Binds to loopback by default: cloudflared and the emulator (10.0.2.2) reach it there.
# Pass -BindHost 0.0.0.0 to serve a phone on the LAN.
param(
    [int]$Port = 8000,
    [string]$BindHost = '127.0.0.1'
)

$exitCode = 1
Push-Location (Join-Path $PSScriptRoot '..' 'backend')
try {
    uv run uvicorn nativeguide.api.app:get_app --factory --host $BindHost --port $Port
    $exitCode = $LASTEXITCODE
}
finally {
    Pop-Location
}
if ($exitCode -ne 0) {
    Write-Host 'Backend exited with an error. Check that DEMO_TOKEN is set, at least 16 characters (see backend/.env.example).'
}
exit $exitCode
