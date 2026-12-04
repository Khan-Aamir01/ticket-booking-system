# ==============================================================================
# Task 32: HikariCP Pool Size Experiment (5, 10, 20, 50) under Identical JMeter Load
# Measures active/idle connections, pending threads, acquisition time, DB CPU,
# V$TRANSACTION / lock snapshot, p95 latency, 409 conflicts, and 5xx errors.
# ==============================================================================
param(
    [int[]]$PoolSizes = @(5, 10, 20, 50),
    [int]$Threads = 100,
    [int]$RampUpSec = 10,
    [int]$DurationSec = 60,
    [string]$AppHost = "localhost",
    [int]$AppPort = 8080,
    [string]$JMeterBin = "jmeter",
    [string]$OracleContainer = "ticket_booking_oracle",
    [string]$OracleSysUser = "system",
    [string]$OracleSysPass = "TicketSecret123",
    [string]$OracleService = "localhost:1521/FREEPDB1",
    [string]$KafkaContainer = "ticket_booking_kafka",
    [string]$KafkaConsumerGroup = "notification-consumer-group"
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$JMeterRoot = Split-Path -Parent $ScriptDir
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $JMeterRoot)
$ResultsDir = Join-Path $JMeterRoot "results"
$DataDir = Join-Path $JMeterRoot "data"
$SeedScript = Join-Path $ScriptDir "seed-and-reset.ps1"
$LocksSql = Join-Path $ScriptDir "inspect_oracle_locks.sql"

if (-not (Get-Command $JMeterBin -ErrorAction SilentlyContinue)) {
    throw "Apache JMeter ('$JMeterBin') not found on PATH."
}

New-Item -ItemType Directory -Force -Path $ResultsDir | Out-Null

function Get-Percentile {
    param([double[]]$SortedValues, [double]$Percentile)
    if ($SortedValues.Length -eq 0) { return 0.0 }
    $idx = [int][Math]::Ceiling(($Percentile / 100.0) * $SortedValues.Length) - 1
    $idx = [Math]::Max(0, [Math]::Min($SortedValues.Length - 1, $idx))
    return $SortedValues[$idx]
}

function Get-ActuatorMetric {
    param([string]$Url, [string]$AdminJwt)
    try {
        $resp = Invoke-RestMethod -Method Get -Uri $Url -Headers @{ Authorization = "Bearer $AdminJwt" } -TimeoutSec 3
        return $resp
    } catch {
        return $null
    }
}

function Get-OracleDbCpuSeconds {
    $sql = @"
SET HEADING OFF FEEDBACK OFF PAGESIZE 0
SELECT ROUND(value / 1000000, 4) FROM v`$sys_time_model WHERE stat_name = 'DB CPU';
EXIT;
"@
    try {
        $out = $sql | docker exec -i $OracleContainer sqlplus -s "$OracleSysUser/$OracleSysPass@$OracleService"
        $val = ($out | Where-Object { $_ -match '^\s*\d+(\.\d+)?\s*$' } | Select-Object -First 1)
        if ($val) { return [double]$val.Trim() }
    } catch {}
    return $null
}

function Get-KafkaConsumerLag {
    param([string]$Container, [string]$Group)
    try {
        $lines = docker exec $Container kafka-consumer-groups --bootstrap-server localhost:9092 --describe --group $Group 2>$null
        $totalLag = 0L
        $found = $false
        foreach ($line in $lines) {
            if ($line -match '^\s*' + [regex]::Escape($Group) + '\s+\S+\s+\d+\s+\S+\s+\S+\s+(\d+)\b') {
                $totalLag += [long]$Matches[1]
                $found = $true
            }
        }
        if ($found) { return $totalLag }
    } catch {}
    return $null
}

Write-Host "[Setup] Packaging Spring Boot JAR for clean repeatable restarts..." -ForegroundColor Cyan
Push-Location $ProjectRoot
try {
    & .\mvnw.cmd -q package -DskipTests
    if ($LASTEXITCODE -ne 0) { throw "Maven package failed" }
} finally {
    Pop-Location
}

$jarFile = Get-ChildItem -Path (Join-Path $ProjectRoot "target") -Filter "ticket-booking-system-*.jar" |
    Where-Object { $_.Name -notlike "*original*" } | Select-Object -First 1
if (-not $jarFile) { throw "Executable JAR not found in target/" }

$summaryRows = @()

Push-Location $JMeterRoot
try {
    foreach ($poolSize in $PoolSizes) {
        Write-Host "`n==================================================================" -ForegroundColor Magenta
        Write-Host "  HIKARI POOL EXPERIMENT: maximum-pool-size = $poolSize ($Threads JMeter threads, ${DurationSec}s)" -ForegroundColor Magenta
        Write-Host "==================================================================" -ForegroundColor Magenta

        # 1. Reset & re-seed Oracle before each run
        & $SeedScript -OracleContainer $OracleContainer
        $adminToken = (Get-Content -Raw (Join-Path $DataDir "admin_token.txt")).Trim()

        # 2. Boot Spring Boot app pinned to the target Hikari pool size
        $existingPort = Get-NetTCPConnection -LocalPort $AppPort -State Listen -ErrorAction SilentlyContinue
        if ($existingPort) {
            throw "Port $AppPort is already in use (PID: $($existingPort[0].OwningProcess)). Stop the existing Spring Boot server before running run-hikari-experiment.ps1 so each pool size starts cleanly."
        }

        $appLog = Join-Path $ResultsDir "app_pool_${poolSize}.log"
        $appErrLog = Join-Path $ResultsDir "app_pool_${poolSize}_err.log"
        $quotedJar = "`"$($jarFile.FullName)`""
        $appArgs = @(
            "-jar", $quotedJar,
            "--server.port=$AppPort",
            "--spring.datasource.hikari.maximum-pool-size=$poolSize",
            "--spring.datasource.hikari.minimum-idle=$poolSize"
        )
        $appProc = Start-Process -FilePath "java" -ArgumentList $appArgs -WorkingDirectory $ProjectRoot `
            -RedirectStandardOutput $appLog -RedirectStandardError $appErrLog -PassThru

        try {
            $healthy = $false
            for ($i = 0; $i -lt 60; $i++) {
                if ($appProc.HasExited) {
                    throw "App process exited early (code $($appProc.ExitCode)) for pool size $poolSize. Check $appLog and $appErrLog."
                }
                Start-Sleep -Seconds 1
                try {
                    $h = Invoke-RestMethod -Uri "http://${AppHost}:${AppPort}/actuator/health" -TimeoutSec 2
                    if ($h.status -eq "UP") { $healthy = $true; break }
                } catch {}
            }
            if (-not $healthy) { throw "App failed to become healthy on port $AppPort for pool size $poolSize" }

            $dbCpuBefore = Get-OracleDbCpuSeconds
            $appProc.Refresh()
            $appCpuBeforeSec = $appProc.TotalProcessorTime.TotalSeconds
            $jtlCsv = Join-Path $ResultsDir "hikari_pool_${poolSize}.csv"
            if (Test-Path $jtlCsv) { Remove-Item $jtlCsv -Force }

            # 3. Start background Actuator + Docker CPU/Mem + Kafka Lag + V$TRANSACTION sampler during JMeter load
            $sampleJob = Start-Job -ScriptBlock {
                param($HostAddr, $PortNum, $Jwt, $ContainerName, $AppPid, $KafkaCont, $KafkaGrp, $LockSqlPath, $SysUser, $SysPass, $Svc, $OutLockFile)
                $activeSamples = @()
                $idleSamples = @()
                $pendingSamples = @()
                $cpuSamples = @()
                $oracleMemSamples = @()
                $appMemSamples = @()
                $kafkaLagSamples = @()
                $lockedCaptured = $false

                for ($tick = 0; $tick -lt 180; $tick++) {
                    Start-Sleep -Seconds 1
                    try {
                        $hAct = Invoke-RestMethod -Uri "http://${HostAddr}:${PortNum}/actuator/metrics/hikaricp.connections.active" -Headers @{ Authorization = "Bearer $Jwt" } -TimeoutSec 2
                        $hIdle = Invoke-RestMethod -Uri "http://${HostAddr}:${PortNum}/actuator/metrics/hikaricp.connections.idle" -Headers @{ Authorization = "Bearer $Jwt" } -TimeoutSec 2
                        $hPend = Invoke-RestMethod -Uri "http://${HostAddr}:${PortNum}/actuator/metrics/hikaricp.connections.pending" -Headers @{ Authorization = "Bearer $Jwt" } -TimeoutSec 2
                        $activeSamples += [double]$hAct.measurements[0].value
                        $idleSamples += [double]$hIdle.measurements[0].value
                        $pendingSamples += [double]$hPend.measurements[0].value
                    } catch {}

                    try {
                        $p = Get-Process -Id $AppPid -ErrorAction Stop
                        $appMemSamples += [double]($p.WorkingSet64 / 1MB)
                    } catch {}

                    if ($tick % 3 -eq 0) {
                        try {
                            $statLine = (docker stats --no-stream --format "{{.CPUPerc}}|{{.MemUsage}}" $ContainerName).Trim()
                            $statParts = $statLine -split '\|'
                            $cpuStr = $statParts[0].Trim().TrimEnd('%')
                            if ($cpuStr -match '^\d+(\.\d+)?$') { $cpuSamples += [double]$cpuStr }
                            if ($statParts.Length -ge 2 -and $statParts[1] -match '^\s*(\d+(?:\.\d+)?)\s*([KMGT]?i?B)') {
                                $val = [double]$Matches[1]
                                $unit = $Matches[2]
                                if ($unit -like 'G*') { $val *= 1024 }
                                elseif ($unit -like 'K*') { $val /= 1024 }
                                $oracleMemSamples += $val
                            }
                        } catch {}
                    }

                    if ($tick % 5 -eq 0) {
                        try {
                            $kLines = docker exec $KafkaCont kafka-consumer-groups --bootstrap-server localhost:9092 --describe --group $KafkaGrp 2>$null
                            $lagSum = 0L; $hasLag = $false
                            foreach ($kl in $kLines) {
                                if ($kl -match '^\s*' + [regex]::Escape($KafkaGrp) + '\s+\S+\s+\d+\s+\S+\s+\S+\s+(\d+)\b') {
                                    $lagSum += [long]$Matches[1]; $hasLag = $true
                                }
                            }
                            if ($hasLag) { $kafkaLagSamples += [double]$lagSum }
                        } catch {}
                    }

                    if (-not $lockedCaptured -and $tick -eq 15) {
                        try {
                            Get-Content -Raw $LockSqlPath | docker exec -i $ContainerName sqlplus -s "$SysUser/$SysPass@$Svc" | Out-File -FilePath $OutLockFile -Encoding utf8
                            $lockedCaptured = $true
                        } catch {}
                    }
                }
                [PSCustomObject]@{
                    MaxActive  = if ($activeSamples.Count)  { ($activeSamples  | Measure-Object -Maximum).Maximum } else { 0 }
                    AvgActive  = if ($activeSamples.Count)  { ($activeSamples  | Measure-Object -Average).Average } else { 0 }
                    MinIdle    = if ($idleSamples.Count)    { ($idleSamples    | Measure-Object -Minimum).Minimum } else { 0 }
                    MaxPending = if ($pendingSamples.Count) { ($pendingSamples | Measure-Object -Maximum).Maximum } else { 0 }
                    AvgOracleContainerCpuPct = if ($cpuSamples.Count) { ($cpuSamples | Measure-Object -Average).Average } else { 0 }
                    MaxOracleMemMB = if ($oracleMemSamples.Count) { ($oracleMemSamples | Measure-Object -Maximum).Maximum } else { 0 }
                    MaxAppMemMB    = if ($appMemSamples.Count)    { ($appMemSamples    | Measure-Object -Maximum).Maximum } else { 0 }
                    MaxKafkaLag    = if ($kafkaLagSamples.Count)  { ($kafkaLagSamples  | Measure-Object -Maximum).Maximum } else { 0 }
                }
            } -ArgumentList $AppHost, $AppPort, $adminToken, $OracleContainer, $appProc.Id, $KafkaContainer, $KafkaConsumerGroup, $LocksSql, $OracleSysUser, $OracleSysPass, $OracleService, (Join-Path $ResultsDir "oracle_locks_pool_${poolSize}.txt")

            # 4. Run JMeter non-GUI load test
            & $JMeterBin -n `
                -t (Join-Path $JMeterRoot "ticket-booking-load.jmx") `
                "-Jhost=$AppHost" `
                "-Jport=$AppPort" `
                "-Jthreads=$Threads" `
                "-Jrampup=$RampUpSec" `
                "-Jduration=$DurationSec" `
                "-JusersCsv=data/users_tokens.csv" `
                -l $jtlCsv

            # Query final cumulative Hikari acquire metrics before shutting down app
            $acqResp = Get-ActuatorMetric -Url "http://${AppHost}:${AppPort}/actuator/metrics/hikaricp.connections.acquire" -AdminJwt $adminToken
            $avgAcqMs = 0.0; $maxAcqMs = 0.0
            if ($acqResp -and $acqResp.measurements) {
                $unitScaleMs = if ($acqResp.baseUnit -eq "milliseconds") { 1.0 } elseif ($acqResp.baseUnit -eq "nanoseconds") { 1.0 / 1000000.0 } else { 1000.0 }
                $cnt = ($acqResp.measurements | Where-Object { $_.statistic -eq "COUNT" } | Select-Object -First 1).value
                $tot = ($acqResp.measurements | Where-Object { $_.statistic -eq "TOTAL_TIME" } | Select-Object -First 1).value
                $max = ($acqResp.measurements | Where-Object { $_.statistic -eq "MAX" } | Select-Object -First 1).value
                if ($cnt -and $cnt -gt 0) { $avgAcqMs = ($tot / $cnt) * $unitScaleMs }
                if ($max) { $maxAcqMs = $max * $unitScaleMs }
            }

            $dbCpuAfter = Get-OracleDbCpuSeconds
            $dbCpuDeltaSec = if ($null -ne $dbCpuBefore -and $null -ne $dbCpuAfter) { [Math]::Round($dbCpuAfter - $dbCpuBefore, 2) } else { 0 }
            $appProc.Refresh()
            $appCpuDeltaSec = [Math]::Round(($appProc.TotalProcessorTime.TotalSeconds - $appCpuBeforeSec), 2)
            $postKafkaLag = Get-KafkaConsumerLag -Container $KafkaContainer -Group $KafkaConsumerGroup

            Stop-Job $sampleJob -ErrorAction SilentlyContinue
            $sampleStats = Receive-Job $sampleJob -ErrorAction SilentlyContinue | Select-Object -First 1
            Remove-Job $sampleJob -Force -ErrorAction SilentlyContinue

            # 5. Parse JMeter CSV (avg, p50, p95, p99, RPS, 409 conflicts vs 5xx errors)
            $jtlRows = Import-Csv $jtlCsv
            [double[]]$latencies = $jtlRows | ForEach-Object { [double]$_.elapsed } | Sort-Object
            $minTs = ($jtlRows | Measure-Object -Property timeStamp -Minimum).Minimum
            $maxTs = ($jtlRows | Measure-Object -Property timeStamp -Maximum).Maximum
            $durSec = [Math]::Max(1.0, ([double]$maxTs - [double]$minTs) / 1000.0)

            $totalCount = @($jtlRows).Count
            $conflicts409 = @($jtlRows | Where-Object { $_.responseCode -eq '409' }).Count
            $errors5xx = @($jtlRows | Where-Object { $_.responseCode -match '^5\d\d$' -or $_.responseCode -notmatch '^\d{3}$' }).Count
            $err5xxPct = if ($totalCount -gt 0) { [Math]::Round(($errors5xx * 100.0) / $totalCount, 2) } else { 0 }

            $summaryRows += [PSCustomObject]@{
                PoolSize       = $poolSize
                MaxActive      = if ($sampleStats) { [Math]::Round($sampleStats.MaxActive, 0) } else { 0 }
                MinIdle        = if ($sampleStats) { [Math]::Round($sampleStats.MinIdle, 0) } else { 0 }
                MaxPending     = if ($sampleStats) { [Math]::Round($sampleStats.MaxPending, 0) } else { 0 }
                AvgAcqMs       = [Math]::Round($avgAcqMs, 2)
                MaxAcqMs       = [Math]::Round($maxAcqMs, 2)
                DbCpuSec       = $dbCpuDeltaSec
                OracleCpuPct   = if ($sampleStats) { [Math]::Round($sampleStats.AvgOracleContainerCpuPct, 1) } else { 0 }
                OracleMemMB    = if ($sampleStats) { [Math]::Round($sampleStats.MaxOracleMemMB, 1) } else { 0 }
                AppCpuSec      = $appCpuDeltaSec
                AppMemMB       = if ($sampleStats) { [Math]::Round($sampleStats.MaxAppMemMB, 1) } else { 0 }
                MaxKafkaLag    = if ($sampleStats) { [Math]::Round($sampleStats.MaxKafkaLag, 0) } elseif ($null -ne $postKafkaLag) { $postKafkaLag } else { 0 }
                AvgLatencyMs   = [Math]::Round(($latencies | Measure-Object -Average).Average, 1)
                P50LatencyMs   = [Math]::Round((Get-Percentile -SortedValues $latencies -Percentile 50), 1)
                P95LatencyMs   = [Math]::Round((Get-Percentile -SortedValues $latencies -Percentile 95), 1)
                P99LatencyMs   = [Math]::Round((Get-Percentile -SortedValues $latencies -Percentile 99), 1)
                RPS            = [Math]::Round($totalCount / $durSec, 1)
                Conflicts409   = $conflicts409
                Errors5xx      = $errors5xx
                ErrorRate5xxPct = $err5xxPct
            }
        } finally {
            if ($appProc -and -not $appProc.HasExited) {
                Stop-Process -Id $appProc.Id -Force -ErrorAction SilentlyContinue
                Start-Sleep -Seconds 2
            }
        }
    }

    $outTablePath = Join-Path $ResultsDir "hikari_pool_comparison.csv"
    $summaryRows | Export-Csv -Path $outTablePath -NoTypeInformation
    Write-Host "`n================ [TASK32: HIKARICP POOL SIZE COMPARISON] ================" -ForegroundColor Green
    $summaryRows | Format-Table -AutoSize
    Write-Host "Saved summary CSV to $outTablePath" -ForegroundColor Cyan
} finally {
    Pop-Location
}
