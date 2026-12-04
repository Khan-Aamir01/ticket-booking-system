# ==============================================================================
# Task 31: Execute All Load Profiles (10, 50, 100, 250, 500 + 10->500 Spike)
# Non-GUI JMeter Execution with Pre-Run DB Reset & Separate 409 vs 5xx Report
# ==============================================================================
param(
    [string]$AppHost = "localhost",
    [int]$AppPort = 8080,
    [int]$SustainedDurationSec = 60,
    [int]$RampUpSec = 10,
    [string]$JMeterBin = "jmeter",
    [string]$OracleContainer = "ticket_booking_oracle"
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$JMeterRoot = Split-Path -Parent $ScriptDir
$ResultsDir = Join-Path $JMeterRoot "results"
$SeedScript = Join-Path $ScriptDir "seed-and-reset.ps1"
$AnalyzerScript = Join-Path $ScriptDir "analyze-results.ps1"

if (-not (Get-Command $JMeterBin -ErrorAction SilentlyContinue)) {
    throw "Apache JMeter ('$JMeterBin') not found on PATH. Install JMeter 5.6+ or pass -JMeterBin 'C:\path\to\jmeter.bat'."
}

New-Item -ItemType Directory -Force -Path $ResultsDir | Out-Null

$profiles = @(
    @{ Name = "10_users";   Threads = 10;  Ramp = 5;  Duration = $SustainedDurationSec },
    @{ Name = "50_users";   Threads = 50;  Ramp = 10; Duration = $SustainedDurationSec },
    @{ Name = "100_users";  Threads = 100; Ramp = 15; Duration = $SustainedDurationSec },
    @{ Name = "250_users";  Threads = 250; Ramp = 20; Duration = $SustainedDurationSec },
    @{ Name = "500_users";  Threads = 500; Ramp = 30; Duration = $SustainedDurationSec }
)

$generatedCsvs = @()

Push-Location $JMeterRoot
try {
    foreach ($p in $profiles) {
        Write-Host "`n==================================================================" -ForegroundColor Magenta
        Write-Host "  PROFILE: $($p.Name) ($($p.Threads) concurrent users, $($p.Duration)s)" -ForegroundColor Magenta
        Write-Host "==================================================================" -ForegroundColor Magenta

        & $SeedScript -OracleContainer $OracleContainer

        $csvOut = Join-Path $ResultsDir "run_$($p.Name).csv"
        $htmlOut = Join-Path $ResultsDir "html_$($p.Name)"
        if (Test-Path $csvOut) { Remove-Item $csvOut -Force }
        if (Test-Path $htmlOut) { Remove-Item $htmlOut -Recurse -Force }

        & $JMeterBin -n `
            -t (Join-Path $JMeterRoot "ticket-booking-load.jmx") `
            "-Jhost=$AppHost" `
            "-Jport=$AppPort" `
            "-Jthreads=$($p.Threads)" `
            "-Jrampup=$($p.Ramp)" `
            "-Jduration=$($p.Duration)" `
            "-JusersCsv=data/users_tokens.csv" `
            -l $csvOut `
            -e -o $htmlOut

        if ($LASTEXITCODE -ne 0) {
            throw "JMeter failed on profile $($p.Name) with exit code $LASTEXITCODE"
        }
        $generatedCsvs += $csvOut
    }

    # Spike test: 10 -> 500 users
    Write-Host "`n==================================================================" -ForegroundColor Magenta
    Write-Host "  PROFILE: spike_10_to_500 (10 baseline -> +490 burst at t=30..60s)" -ForegroundColor Magenta
    Write-Host "==================================================================" -ForegroundColor Magenta

    & $SeedScript -OracleContainer $OracleContainer

    $spikeCsv = Join-Path $ResultsDir "run_spike_10_to_500.csv"
    $spikeHtml = Join-Path $ResultsDir "html_spike_10_to_500"
    if (Test-Path $spikeCsv) { Remove-Item $spikeCsv -Force }
    if (Test-Path $spikeHtml) { Remove-Item $spikeHtml -Recurse -Force }

    & $JMeterBin -n `
        -t (Join-Path $JMeterRoot "ticket-booking-spike.jmx") `
        "-Jhost=$AppHost" `
        "-Jport=$AppPort" `
        "-JbaselineThreads=10" `
        "-JspikeThreads=490" `
        "-JspikeDelay=30" `
        "-JspikeDuration=30" `
        "-JtotalDuration=120" `
        "-JusersCsv=data/users_tokens.csv" `
        -l $spikeCsv `
        -e -o $spikeHtml

    if ($LASTEXITCODE -ne 0) {
        throw "JMeter failed on spike profile with exit code $LASTEXITCODE"
    }
    $generatedCsvs += $spikeCsv

    & $AnalyzerScript -CsvFiles $generatedCsvs
} finally {
    Pop-Location
}
