# ==============================================================================
# Task 31: Reset Oracle Data & Generate Pre-Created Users + Signed JWTs CSV
# ==============================================================================
param(
    [string]$OracleContainer = "ticket_booking_oracle",
    [string]$DbUser = "ticket_user",
    [string]$DbPassword = "ticket_pass",
    [string]$DbService = "localhost:1521/FREEPDB1",
    [string]$JwtSecret = $(if ($env:JWT_SECRET) { $env:JWT_SECRET } else { "ZGV2LW9ubHktbG9jYWwtMjU2LWJpdC1qd3Qtc2VjcmV0LWtleS1mb3ItdGlja2V0LWJvb2tpbmc=" }),
    [int]$TokenExpirySeconds = 3600
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$JMeterRoot = Split-Path -Parent $ScriptDir
$DataDir = Join-Path $JMeterRoot "data"
$SqlPath = Join-Path $ScriptDir "reset_and_seed.sql"

New-Item -ItemType Directory -Force -Path $DataDir | Out-Null

function ConvertTo-Base64Url {
    param([byte[]]$Bytes)
    $b64 = [Convert]::ToBase64String($Bytes)
    return $b64.TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

function Get-JwtSigningKeyBytes {
    param([string]$Secret)
    $trimmed = $Secret.Trim()
    try {
        return [Convert]::FromBase64String($trimmed)
    } catch {
        return [System.Text.Encoding]::UTF8.GetBytes($trimmed)
    }
}

function New-SignedAccessJwt {
    param(
        [long]$UserId,
        [string]$Email,
        [string]$FullName,
        [string]$Role,
        [byte[]]$KeyBytes,
        [int]$TtlSeconds
    )
    $now = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $exp = $now + $TtlSeconds

    $headerJson = '{"alg":"HS256","typ":"JWT"}'
    $payloadObj = [ordered]@{
        userId    = $UserId
        role      = "ROLE_$Role"
        fullName  = $FullName
        tokenType = "ACCESS"
        sub       = $Email
        iat       = $now
        exp       = $exp
    }
    $payloadJson = ($payloadObj | ConvertTo-Json -Compress)

    $headerPart = ConvertTo-Base64Url ([System.Text.Encoding]::UTF8.GetBytes($headerJson))
    $payloadPart = ConvertTo-Base64Url ([System.Text.Encoding]::UTF8.GetBytes($payloadJson))
    $signingInput = "$headerPart.$payloadPart"

    $hmac = New-Object System.Security.Cryptography.HMACSHA256
    $hmac.Key = $KeyBytes
    $sigBytes = $hmac.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($signingInput))
    $sigPart = ConvertTo-Base64Url $sigBytes
    return "$signingInput.$sigPart"
}

Write-Host "[1/3] Resetting & seeding Oracle database in container '$OracleContainer'..." -ForegroundColor Cyan
Get-Content -Raw $SqlPath | docker exec -i $OracleContainer sqlplus -s "$DbUser/$DbPassword@$DbService"
if ($LASTEXITCODE -ne 0) {
    throw "Oracle seed/reset SQL execution failed with exit code $LASTEXITCODE"
}

Write-Host "[2/3] Querying seeded users from Oracle..." -ForegroundColor Cyan
$querySql = @"
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 300 TRIMSPOOL ON
SELECT id || ',' || email || ',' || full_name || ',' || role
FROM users
WHERE email LIKE 'loaduser%@perf.local'
ORDER BY id;
EXIT;
"@

$rawUsers = $querySql | docker exec -i $OracleContainer sqlplus -s "$DbUser/$DbPassword@$DbService"
if ($LASTEXITCODE -ne 0) {
    throw "Failed to export seeded users from Oracle"
}

$keyBytes = Get-JwtSigningKeyBytes -Secret $JwtSecret
$usersCsvPath = Join-Path $DataDir "users_tokens.csv"
$lines = New-Object System.Collections.Generic.List[string]
$lines.Add("userId,email,token")

$count = 0
foreach ($line in $rawUsers) {
    $trimmed = $line.Trim()
    if ([string]::IsNullOrWhiteSpace($trimmed)) { continue }
    $parts = $trimmed.Split(',')
    if ($parts.Length -lt 4) { continue }

    $uid = [long]$parts[0].Trim()
    $email = $parts[1].Trim()
    $fullName = $parts[2].Trim()
    $role = $parts[3].Trim()

    $jwt = New-SignedAccessJwt -UserId $uid -Email $email -FullName $fullName -Role $role -KeyBytes $keyBytes -TtlSeconds $TokenExpirySeconds
    $lines.Add("$uid,$email,$jwt")
    $count++
}

if ($count -eq 0) {
    throw "Zero load-test users were exported from Oracle. Verify database seed succeeded."
}

[System.IO.File]::WriteAllLines($usersCsvPath, $lines, [System.Text.UTF8Encoding]::new($false))
Write-Host "[3/3] Generated $count pre-authenticated user tokens in $usersCsvPath" -ForegroundColor Green

# Also generate ADMIN JWT for Task 26-protected Actuator metrics queries
$adminQuerySql = @"
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 300 TRIMSPOOL ON
SELECT id || ',' || email || ',' || full_name || ',' || role
FROM users
WHERE email = 'perfadmin@perf.local'
  AND ROWNUM = 1;
EXIT;
"@
$rawAdmin = $adminQuerySql | docker exec -i $OracleContainer sqlplus -s "$DbUser/$DbPassword@$DbService"
foreach ($aline in $rawAdmin) {
    $atrim = $aline.Trim()
    if ([string]::IsNullOrWhiteSpace($atrim)) { continue }
    $aparts = $atrim.Split(',')
    if ($aparts.Length -ge 4) {
        $adminJwt = New-SignedAccessJwt -UserId ([long]$aparts[0].Trim()) -Email $aparts[1].Trim() -FullName $aparts[2].Trim() -Role $aparts[3].Trim() -KeyBytes $keyBytes -TtlSeconds $TokenExpirySeconds
        $adminTokenPath = Join-Path $DataDir "admin_token.txt"
        [System.IO.File]::WriteAllText($adminTokenPath, $adminJwt, [System.Text.UTF8Encoding]::new($false))
        Write-Host "Generated ADMIN Actuator token in $adminTokenPath" -ForegroundColor Green
        break
    }
}
