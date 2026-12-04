# ==============================================================================
# Task 31: JMeter CSV Result Analyzer (Separates 409 Business Conflicts vs 5xx)
# ==============================================================================
param(
    [Parameter(Mandatory = $true)]
    [string[]]$CsvFiles
)

$ErrorActionPreference = "Stop"

function Get-Percentile {
    param([double[]]$SortedValues, [double]$Percentile)
    if ($SortedValues.Length -eq 0) { return 0.0 }
    $idx = [int][Math]::Ceiling(($Percentile / 100.0) * $SortedValues.Length) - 1
    $idx = [Math]::Max(0, [Math]::Min($SortedValues.Length - 1, $idx))
    return $SortedValues[$idx]
}

foreach ($file in $CsvFiles) {
    if (-not (Test-Path $file)) {
        Write-Warning "Skipping missing CSV: $file"
        continue
    }

    $rows = Import-Csv $file
    if ($rows.Count -eq 0) {
        Write-Warning "Empty CSV: $file"
        continue
    }

    Write-Host "`n================ [JMETER REPORT: $(Split-Path -Leaf $file)] ================" -ForegroundColor Cyan

    $minTs = ($rows | Measure-Object -Property timeStamp -Minimum).Minimum
    $maxTs = ($rows | Measure-Object -Property timeStamp -Maximum).Maximum
    $durationSec = [Math]::Max(1.0, ([double]$maxTs - [double]$minTs) / 1000.0)

    $grouped = $rows | Group-Object -Property label
    $summary = @()

    foreach ($g in $grouped) {
        $samples = $g.Group
        $total = @($samples).Count
        $ok2xx = @($samples | Where-Object { $_.responseCode -match '^2\d\d$' }).Count
        $conflicts409 = @($samples | Where-Object { $_.responseCode -eq '409' }).Count
        $other4xx = @($samples | Where-Object { $_.responseCode -match '^4\d\d$' -and $_.responseCode -ne '409' }).Count
        $errors5xx = @($samples | Where-Object { $_.responseCode -match '^5\d\d$' -or $_.responseCode -notmatch '^\d{3}$' }).Count

        [double[]]$latencies = $samples | ForEach-Object { [double]$_.elapsed } | Sort-Object
        $avgMs = ($latencies | Measure-Object -Average).Average
        $p50 = Get-Percentile -SortedValues $latencies -Percentile 50
        $p95 = Get-Percentile -SortedValues $latencies -Percentile 95
        $p99 = Get-Percentile -SortedValues $latencies -Percentile 99
        $rps = [Math]::Round($total / $durationSec, 2)

        $summary += [PSCustomObject]@{
            Endpoint         = $g.Name
            Total            = $total
            Ok2xx            = $ok2xx
            Conflict409_Exp  = $conflicts409
            Other4xx         = $other4xx
            Errors5xx_Net    = $errors5xx
            AvgMs            = [Math]::Round($avgMs, 1)
            P50Ms            = [Math]::Round($p50, 1)
            P95Ms            = [Math]::Round($p95, 1)
            P99Ms            = [Math]::Round($p99, 1)
            RPS              = $rps
        }
    }

    $summary | Format-Table -AutoSize

    $totAll = @($rows).Count
    $tot409 = @($rows | Where-Object { $_.responseCode -eq '409' }).Count
    $tot5xx = @($rows | Where-Object { $_.responseCode -match '^5\d\d$' -or $_.responseCode -notmatch '^\d{3}$' }).Count
    $tot4xxOther = @($rows | Where-Object { $_.responseCode -match '^4\d\d$' -and $_.responseCode -ne '409' }).Count
    $conflictPct = [Math]::Round(($tot409 / $totAll) * 100.0, 2)
    $err5xxPct = [Math]::Round(($tot5xx / $totAll) * 100.0, 2)

    Write-Host ("Totals -> Samples: {0} | 409 Business Conflicts (Expected): {1} ({2}%) | Other 4xx: {3} | 5xx/Network Errors: {4} ({5}%) | Overall RPS: {6}" -f `
        $totAll, $tot409, $conflictPct, $tot4xxOther, $tot5xx, $err5xxPct, [Math]::Round($totAll / $durationSec, 2)) -ForegroundColor Yellow
}
