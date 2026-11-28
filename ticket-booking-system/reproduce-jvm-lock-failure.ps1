# ==============================================================================
# REPRODUCIBLE EXPERIMENT: Cross-JVM Double Booking under JVM-Only Locking
#
# PURPOSE:
# Demonstrates that JVM-level locks (synchronized / ReentrantLock) CANNOT
# coordinate or protect shared database state across multiple application nodes.
#
# PREREQUISITES:
# 1. Oracle DB running via Docker (docker compose up -d)
# 2. Terminal 1: Run Spring Boot Instance A on port 8080:
#      $env:SERVER_PORT=8080; .\mvnw.cmd spring-boot:run
# 3. Terminal 2: Run Spring Boot Instance B on port 8081:
#      $env:SERVER_PORT=8081; .\mvnw.cmd spring-boot:run
# 4. Terminal 3: Run this script:
#      powershell -ExecutionPolicy Bypass -File .\reproduce-jvm-lock-failure.ps1
# ==============================================================================

$NodeA = "http://localhost:8080"
$NodeB = "http://localhost:8081"
$ErrorActionPreference = "Stop"

Write-Host "==================================================================" -ForegroundColor Cyan
Write-Host "  EXPERIMENT: CROSS-JVM LOCK FAILURE & RACE CONDITION DEMO        " -ForegroundColor Cyan
Write-Host "==================================================================" -ForegroundColor Cyan

# 1. Verify health of both instances
Write-Host "`n1. Checking connectivity to Instance A (8080) and Instance B (8081)..." -ForegroundColor Yellow
try {
    $healthA = Invoke-RestMethod -Uri "$NodeA/actuator/health" -Method Get
    Write-Host "   ✅ Node A (Port 8080) is UP (Status: $($healthA.status))" -ForegroundColor Green
} catch {
    Write-Host "   ❌ Node A (Port 8080) is not reachable! Please start it in another terminal." -ForegroundColor Red
    exit 1
}

try {
    $healthB = Invoke-RestMethod -Uri "$NodeB/actuator/health" -Method Get
    Write-Host "   ✅ Node B (Port 8081) is UP (Status: $($healthB.status))" -ForegroundColor Green
} catch {
    Write-Host "   ❌ Node B (Port 8081) is not reachable! Please start it in another terminal with `$env:SERVER_PORT=8081" -ForegroundColor Red
    exit 1
}

# 2. Register/Login two distinct customer accounts
Write-Host "`n2. Authenticating Customer A on Node A and Customer B on Node B..." -ForegroundColor Yellow
$userAEmail = "customer_a_$(Get-Random)@cinema.com"
$userBEmail = "customer_b_$(Get-Random)@cinema.com"

Invoke-RestMethod -Uri "$NodeA/api/auth/register" -Method Post -ContentType "application/json" -Body (@{
    email = $userAEmail; password = "Password@123"; fullName = "Customer A"; role = "CUSTOMER"
} | ConvertTo-Json) | Out-Null

$tokenA = (Invoke-RestMethod -Uri "$NodeA/api/auth/login" -Method Post -ContentType "application/json" -Body (@{
    email = $userAEmail; password = "Password@123"
} | ConvertTo-Json)).data.token

Invoke-RestMethod -Uri "$NodeB/api/auth/register" -Method Post -ContentType "application/json" -Body (@{
    email = $userBEmail; password = "Password@123"; fullName = "Customer B"; role = "CUSTOMER"
} | ConvertTo-Json) | Out-Null

$tokenB = (Invoke-RestMethod -Uri "$NodeB/api/auth/login" -Method Post -ContentType "application/json" -Body (@{
    email = $userBEmail; password = "Password@123"
} | ConvertTo-Json)).data.token

Write-Host "   ✅ Customer A token acquired on Node A" -ForegroundColor Green
Write-Host "   ✅ Customer B token acquired on Node B" -ForegroundColor Green

# 3. Find an available show and seat
Write-Host "`n3. Discovering scheduled shows and seats..." -ForegroundColor Yellow
$shows = (Invoke-RestMethod -Uri "$NodeA/api/shows" -Method Get).data
if (-not $shows -or $shows.Count -eq 0) {
    Write-Host "   ⚠️ No shows found. Run test-apis.ps1 first to generate test movie/theatre/screen/show data." -ForegroundColor Yellow
    exit 1
}
$targetShow = $shows[0]
$seats = (Invoke-RestMethod -Uri "$NodeA/api/shows/$($targetShow.id)/seats" -Method Get).data
$availableSeats = $seats | Where-Object { $_.status -eq "AVAILABLE" }
if (-not $availableSeats -or $availableSeats.Count -eq 0) {
    Write-Host "   ⚠️ No available seats found for show $($targetShow.id)." -ForegroundColor Yellow
    exit 1
}
$targetSeat = $availableSeats[0]

Write-Host "   🎯 TARGET SHOW ID: $($targetShow.id) ('$($targetShow.movieTitle)')" -ForegroundColor Cyan
Write-Host "   🎯 TARGET SEAT ID: $($targetSeat.id) (Seat Number: $($targetSeat.seatNumber), Category: $($targetSeat.category))" -ForegroundColor Cyan

# 4. Fire simultaneous parallel requests targeting the exact same seat
Write-Host "`n4. Firing PARALLEL requests to Node A (8080) and Node B (8081) for the SAME seat..." -ForegroundColor Yellow
Write-Host "   - Node A thread will acquire Node A's ReentrantLock(showId=$($targetShow.id))" -ForegroundColor Gray
Write-Host "   - Node B thread will acquire Node B's ReentrantLock(showId=$($targetShow.id))" -ForegroundColor Gray
Write-Host "   - Notice: The two ReentrantLocks live on DIFFERENT memory heaps with ZERO synchronization!" -ForegroundColor Magenta

$bodyA = @{
    showId = $targetShow.id
    showSeatIds = @($targetSeat.id)
    idempotencyKey = "node-a-" + [System.Guid]::NewGuid().ToString()
} | ConvertTo-Json

$bodyB = @{
    showId = $targetShow.id
    showSeatIds = @($targetSeat.id)
    idempotencyKey = "node-b-" + [System.Guid]::NewGuid().ToString()
} | ConvertTo-Json

$jobA = Start-Job -ScriptBlock {
    param($url, $token, $body)
    try {
        $headers = @{ "Authorization" = "Bearer $token"; "Content-Type" = "application/json" }
        $resp = Invoke-RestMethod -Uri "$url/api/reservations" -Method Post -Headers $headers -Body $body
        return @{ Success = $true; Node = "Node A (8080)"; Data = $resp }
    } catch {
        return @{ Success = $false; Node = "Node A (8080)"; Error = $_.Exception.Message }
    }
} -ArgumentList $NodeA, $tokenA, $bodyA

$jobB = Start-Job -ScriptBlock {
    param($url, $token, $body)
    try {
        $headers = @{ "Authorization" = "Bearer $token"; "Content-Type" = "application/json" }
        $resp = Invoke-RestMethod -Uri "$url/api/reservations" -Method Post -Headers $headers -Body $body
        return @{ Success = $true; Node = "Node B (8081)"; Data = $resp }
    } catch {
        return @{ Success = $false; Node = "Node B (8081)"; Error = $_.Exception.Message }
    }
} -ArgumentList $NodeB, $tokenB, $bodyB

$results = Wait-Job $jobA, $jobB | Receive-Job

Write-Host "`n5. EXPERIMENT OUTCOME:" -ForegroundColor Yellow
foreach ($res in $results) {
    if ($res.Success) {
        Write-Host "   [SUCCESS] $($res.Node): Created Reservation ID $($res.Data.data.id) (Status: $($res.Data.data.status))" -ForegroundColor Green
    } else {
        Write-Host "   [FAILED]  $($res.Node): Error: $($res.Error)" -ForegroundColor Red
    }
}

Write-Host "`n==================================================================" -ForegroundColor Cyan
Write-Host "  WHY THIS HAPPENED (ARCHITECTURAL ROOT CAUSE):                    " -ForegroundColor Cyan
Write-Host "==================================================================" -ForegroundColor Cyan
Write-Host "1. Node A (PID 1) and Node B (PID 2) are completely isolated OS processes." -ForegroundColor Gray
Write-Host "2. ReentrantLock lives exclusively inside JVM heap memory address space." -ForegroundColor Gray
Write-Host "3. Under READ COMMITTED database isolation, both transactions read" -ForegroundColor Gray
Write-Host "   'status = AVAILABLE' simultaneously before either transaction committed." -ForegroundColor Gray
Write-Host "4. CONCLUSION: JVM-level synchronization cannot protect distributed state." -ForegroundColor Red
Write-Host "   Distributed coordination requires Database Locking (SELECT FOR UPDATE)" -ForegroundColor Yellow
Write-Host "   or a Distributed Lock (Redis Redlock / Hazelcast)." -ForegroundColor Yellow
Write-Host "==================================================================`n" -ForegroundColor Cyan
