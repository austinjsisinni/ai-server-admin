# run-smoke-test.ps1
# ─────────────────────────────────────────────────────────────────────────────
# Run the GitHub Actions smoke-test workflow locally using `act`.
#
# Prerequisites (all already installed on this machine):
#   • act   (chocolatey: choco install act-cli)
#   • Docker Desktop (must be running)
#   • Java 21 / Maven (used inside the act container via setup-java)
#
# Usage:
#   .\run-smoke-test.ps1            # full smoke test
#   .\run-smoke-test.ps1 -DryRun    # list jobs without executing
#   .\run-smoke-test.ps1 -Verbose   # extra act debug output
# ─────────────────────────────────────────────────────────────────────────────
param(
    [switch]$DryRun,
    [switch]$Verbose
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$RepoRoot = "$PSScriptRoot"
$SecretsFile = Join-Path $RepoRoot ".secrets"

# ── Preflight checks ──────────────────────────────────────────────────────────
Write-Host "`n=== Preflight ===" -ForegroundColor Cyan

if (-not (Get-Command act -ErrorAction SilentlyContinue)) {
    Write-Error "act is not on PATH. Install with: choco install act-cli"
}
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Error "docker is not on PATH. Install Docker Desktop."
}

$dockerInfo = docker info 2>&1 | Out-String
if ($dockerInfo -match "cannot connect|failed to connect") {
    Write-Host "Docker Desktop is not running. Starting it..." -ForegroundColor Yellow
    Start-Process "C:\Program Files\Docker\Docker\Docker Desktop.exe"
    Write-Host "Waiting up to 90s for Docker daemon..."
    $waited = 0
    while ($waited -lt 90) {
        Start-Sleep -Seconds 5; $waited += 5
        $info = docker info 2>&1 | Out-String
        if ($info -notmatch "cannot connect|failed") { break }
        Write-Host "  ... $waited s"
    }
}
Write-Host "  Docker: OK" -ForegroundColor Green
Write-Host "  act:    $(act --version)" -ForegroundColor Green

# ── Refresh GitHub token in .secrets ─────────────────────────────────────────
if (Get-Command gh -ErrorAction SilentlyContinue) {
    $ghStatus = gh auth status 2>&1 | Out-String
    if ($ghStatus -notmatch "not logged") {
        Write-Host "  Refreshing GitHub token in .secrets..." -ForegroundColor DarkGray
        $token = gh auth token
        $bytes = [System.Text.Encoding]::ASCII.GetBytes("GITHUB_TOKEN=$token`n")
        [System.IO.File]::WriteAllBytes($SecretsFile, $bytes)
    }
}

# ── Docker Desktop Linux engine ───────────────────────────────────────────────
# act must talk to Docker Desktop's Linux engine (not the Windows default pipe)
# so that /var/run/docker.sock is mounted as a real Unix socket inside the
# runner container, enabling docker-in-docker (DinD) to work.
$linuxPipe = "npipe:////./pipe/dockerDesktopLinuxEngine"
$env:DOCKER_HOST = $linuxPipe
Write-Host "  DOCKER_HOST set to Linux engine: $linuxPipe" -ForegroundColor DarkGray

# ── Build act args ────────────────────────────────────────────────────────────
# Core flags are in ~/.actrc — only add run-specific overrides here.
$actArgs = @("-W", ".github/workflows/smoke-test.yml")

if ($DryRun)  { $actArgs += "-n" }
if ($Verbose) { $actArgs += "--verbose" }

# ── Run ───────────────────────────────────────────────────────────────────────
Write-Host "`n=== Running workflow: smoke-test.yml ===" -ForegroundColor Cyan
Write-Host "  act $($actArgs -join ' ')`n" -ForegroundColor DarkGray

Push-Location $RepoRoot
try {
    act @actArgs
    if ($LASTEXITCODE -eq 0) {
        Write-Host "`n=== SMOKE TEST PASSED ===" -ForegroundColor Green
    } else {
        Write-Host "`n=== SMOKE TEST FAILED (exit $LASTEXITCODE) ===" -ForegroundColor Red
        exit $LASTEXITCODE
    }
} finally {
    Pop-Location
    $env:DOCKER_HOST = $null  # restore default
}
