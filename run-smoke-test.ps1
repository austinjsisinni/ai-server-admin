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

$dockerInfo = docker info 2>&1 | Out-String
if ($dockerInfo -match "cannot connect|failed|error") {
    Write-Error "Docker daemon is not running. Please start Docker Desktop."
}
Write-Host "  Docker: OK" -ForegroundColor Green
Write-Host "  act:    $(act --version)" -ForegroundColor Green

# ── Build act args ────────────────────────────────────────────────────────────
$actArgs = @(
    "-W", ".github/workflows/smoke-test.yml",
    "--secret-file", $SecretsFile,
    # Bind the host Docker socket into the act container so it can
    # run `docker run itzg/minecraft-server` as a sibling container.
    "--container-daemon-socket", "//./pipe/docker_engine",
    # Use the full Ubuntu image (catthehacker) which has most CI tools pre-installed.
    "-P", "ubuntu-latest=catthehacker/ubuntu:act-latest",
    "--pull=false"
)

if ($DryRun)  { $actArgs += "--dryrun" }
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
}
