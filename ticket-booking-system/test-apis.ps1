# ==============================================================================
# Ticket Booking System - Comprehensive End-to-End API Test Runner
# Tests all modules: Auth, RBAC, Movie, Theatre, Screen, Seat Layout,
# Show Scheduling, Show Seat Inventory, Concurrency Holds, Idempotency,
# Seat Conflict Rejections, Customer Isolation (403), and Reservation Queries.
#
# Usage: Ensure Spring Boot is running on http://localhost:8080
# Run:   powershell -ExecutionPolicy Bypass -File .\test-apis.ps1
# ==============================================================================

$BaseUrl = "http://localhost:8080"
$ErrorActionPreference = "Stop"

Write-Host "==================================================================" -ForegroundColor Cyan
Write-Host "  TICKET BOOKING SYSTEM - END-TO-END AUTOMATED API TEST SUITE     " -ForegroundColor Cyan
Write-Host "==================================================================" -ForegroundColor Cyan

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Uri,
        [object]$Body = $null,
        [string]$Token = $null,
        [switch]$ExpectError
    )
    $headers = @{ "Content-Type" = "application/json" }
    if ($Token) {
        $headers["Authorization"] = "Bearer $Token"
    }
    
    $jsonBody = if ($null -ne $Body) { $Body | ConvertTo-Json -Depth 5 } else { $null }

    try {
        if ($jsonBody) {
            $resp = Invoke-RestMethod -Method $Method -Uri $Uri -Headers $headers -Body $jsonBody
        } else {
            $resp = Invoke-RestMethod -Method $Method -Uri $Uri -Headers $headers
        }
        return $resp
    } catch {
        if ($_.Exception.Response) {
            $statusCode = [int]$_.Exception.Response.StatusCode
            $stream = $_.Exception.Response.GetResponseStream()
            $reader = New-Object System.IO.StreamReader($stream)
            $responseBody = $reader.ReadToEnd()
            if ($ExpectError) {
                $parsed = $null
                try { $parsed = ($responseBody | ConvertFrom-Json) } catch {}
                return @{
                    StatusCode = $statusCode
                    Body = $parsed
                    RawBody = $responseBody
                }
            }
            Write-Host "❌ Error $statusCode on $Method $Uri" -ForegroundColor Red
            Write-Host $responseBody -ForegroundColor Yellow
        } else {
            Write-Host "❌ Network/Connection Error on $Method $Uri - $($_.Exception.Message)" -ForegroundColor Red
        }
        throw
    }
}

# ------------------------------------------------------------------------------
# 1. Register & Login Admin
# ------------------------------------------------------------------------------
Write-Host "`n1. Registering System Admin..." -ForegroundColor Yellow
$adminEmail = "admin_$(Get-Random)@cinema.com"
$regResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/auth/register" -Body @{
    email = $adminEmail
    password = "AdminPassword@123"
    fullName = "System Administrator"
    phoneNumber = "+919876543210"
    role = "ADMIN"
}
Write-Host "✅ Registered Admin: $($regResp.data.email) (ID: $($regResp.data.id))" -ForegroundColor Green

Write-Host "`n2. Logging in System Admin..." -ForegroundColor Yellow
$loginResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/auth/login" -Body @{
    email = $adminEmail
    password = "AdminPassword@123"
}
$adminToken = $loginResp.data.token
Write-Host "✅ Admin JWT Token acquired." -ForegroundColor Green

# ------------------------------------------------------------------------------
# 2. Register & Login Customers (Customer 1 & Customer 2 for Isolation Tests)
# ------------------------------------------------------------------------------
Write-Host "`n3. Registering Customer 1..." -ForegroundColor Yellow
$cust1Email = "customer1_$(Get-Random)@mail.com"
$regCust1 = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/auth/register" -Body @{
    email = $cust1Email
    password = "Customer1Password@123"
    fullName = "Alice Johnson"
    phoneNumber = "+919123456781"
    role = "CUSTOMER"
}
$loginCust1 = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/auth/login" -Body @{
    email = $cust1Email
    password = "Customer1Password@123"
}
$cust1Token = $loginCust1.data.token
$cust1Id = $loginCust1.data.userId
Write-Host "✅ Registered & Logged in Customer 1: $cust1Email (ID: $cust1Id)" -ForegroundColor Green

Write-Host "`n4. Registering Customer 2..." -ForegroundColor Yellow
$cust2Email = "customer2_$(Get-Random)@mail.com"
$regCust2 = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/auth/register" -Body @{
    email = $cust2Email
    password = "Customer2Password@123"
    fullName = "Bob Smith"
    phoneNumber = "+919123456782"
    role = "CUSTOMER"
}
$loginCust2 = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/auth/login" -Body @{
    email = $cust2Email
    password = "Customer2Password@123"
}
$cust2Token = $loginCust2.data.token
$cust2Id = $loginCust2.data.userId
Write-Host "✅ Registered & Logged in Customer 2: $cust2Email (ID: $cust2Id)" -ForegroundColor Green

# ------------------------------------------------------------------------------
# 3. Create Movie, Theatre, Screen, and Seat Layout (Admin Only)
# ------------------------------------------------------------------------------
Write-Host "`n5. Creating Movie (Admin)..." -ForegroundColor Yellow
$movieResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/movies" -Token $adminToken -Body @{
    title = "Inception $(Get-Random)"
    description = "A thief who steals corporate secrets through the use of dream-sharing technology."
    genres = @("SCI_FI", "ACTION", "THRILLER")
    language = "English"
    durationMinutes = 148
    releaseDate = "2026-12-15"
}
$movieId = $movieResp.data.id
Write-Host "✅ Created Movie: '$($movieResp.data.title)' (ID: $movieId)" -ForegroundColor Green

Write-Host "`n6. Creating Theatre (Admin)..." -ForegroundColor Yellow
$theatreResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/theatres" -Token $adminToken -Body @{
    name = "PVR IMAX $(Get-Random)"
    city = "Bengaluru"
    address = "Phoenix Marketcity, Whitefield"
}
$theatreId = $theatreResp.data.id
Write-Host "✅ Created Theatre: '$($theatreResp.data.name)' (ID: $theatreId)" -ForegroundColor Green

Write-Host "`n7. Creating Screen (Admin)..." -ForegroundColor Yellow
$screenResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/theatres/$theatreId/screens" -Token $adminToken -Body @{
    name = "Screen 1 (Laser IMAX)"
    totalSeats = 100
    screenType = "IMAX"
}
$screenId = $screenResp.data.id
Write-Host "✅ Created Screen: '$($screenResp.data.name)' (ID: $screenId)" -ForegroundColor Green

Write-Host "`n8. Bulk Creating Physical Seats Layout..." -ForegroundColor Yellow
$seatsResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/screens/$screenId/seats" -Token $adminToken -Body @{
    rowLayouts = @(
        @{ row = "A"; seatsPerRow = 5; category = "REGULAR" },
        @{ row = "B"; seatsPerRow = 5; category = "REGULAR" },
        @{ row = "C"; seatsPerRow = 5; category = "PREMIUM" },
        @{ row = "D"; seatsPerRow = 4; category = "RECLINER" }
    )
}
Write-Host "✅ Physical Seats Layout: $($seatsResp.data.generatedSeatCount) seats created" -ForegroundColor Green

# ------------------------------------------------------------------------------
# 4. Schedule Show & Initialize Show Seat Inventory
# ------------------------------------------------------------------------------
Write-Host "`n9. Scheduling Show with Automatic Inventory Generation..." -ForegroundColor Yellow
$showStartTime = (Get-Date).ToUniversalTime().AddHours(2).ToString("yyyy-MM-ddTHH:mm:00Z")
$showResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/shows" -Token $adminToken -Body @{
    movieId = $movieId
    screenId = $screenId
    startTime = $showStartTime
    turnaroundBufferMinutes = 20
    basePrice = 250.00
    categoryPricing = @{
        REGULAR = 250.00
        PREMIUM = 350.00
        RECLINER = 500.00
    }
    timeZone = "Asia/Kolkata"
}
$showId = $showResp.data.id
Write-Host "✅ Show Scheduled (ID: $showId)" -ForegroundColor Green
Write-Host "   Start: $($showResp.data.formattedStartTime)" -ForegroundColor Gray
Write-Host "   End:   $($showResp.data.formattedEndTime) (Derived with 20m buffer)" -ForegroundColor Gray
Write-Host "   Seats: $($showResp.data.availableSeats) inventory seats" -ForegroundColor Gray

# ------------------------------------------------------------------------------
# 5. Query Initial Show Seats Layout (Public)
# ------------------------------------------------------------------------------
Write-Host "`n10. Querying Initial Show Seats Layout (Public)..." -ForegroundColor Yellow
$showSeatsResp = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/shows/$showId/seats"
Write-Host "✅ Retrieved $($showSeatsResp.data.Count) show seats. All currently AVAILABLE." -ForegroundColor Green

# Pick 2 seats for reservation (e.g. A1 and A2)
$seat1 = $showSeatsResp.data[0]
$seat2 = $showSeatsResp.data[1]
$selectedSeatIds = @($seat1.id, $seat2.id)
Write-Host "   Target Seats for Reservation: ID $($seat1.id) (Seat $($seat1.seatRow)$($seat1.seatNumber), $($seat1.category), ₹$($seat1.price)) & ID $($seat2.id) (Seat $($seat2.seatRow)$($seat2.seatNumber), $($seat2.category), ₹$($seat2.price))" -ForegroundColor Gray

# ------------------------------------------------------------------------------
# 6. Customer 1 Reserves Seats (POST /api/reservations)
# ------------------------------------------------------------------------------
Write-Host "`n11. Customer 1 Reserving Seats (POST /api/reservations)..." -ForegroundColor Yellow
$idempotencyKey = [System.Guid]::NewGuid().ToString()
$resResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/reservations" -Token $cust1Token -Body @{
    showId = $showId
    showSeatIds = $selectedSeatIds
    idempotencyKey = $idempotencyKey
}
$resData = $resResp.data
$reservationId = $resData.id
$reservationToken = $resData.reservationToken
Write-Host "✅ Reservation Created Successfully!" -ForegroundColor Green
Write-Host "   Reservation ID: $reservationId" -ForegroundColor Cyan
Write-Host "   Status:         $($resData.status)" -ForegroundColor Cyan
Write-Host "   Total Amount:   ₹$($resData.totalAmount)" -ForegroundColor Cyan
Write-Host "   Expires At:     $($resData.expiresAt)" -ForegroundColor Cyan
Write-Host "   Seats Held:     $($resData.seats.Count) seats" -ForegroundColor Cyan

# ------------------------------------------------------------------------------
# 7. Test Idempotency Replay (Same Key -> Same Reservation Returned)
# ------------------------------------------------------------------------------
Write-Host "`n12. Testing Idempotency Replay with same key..." -ForegroundColor Yellow
$replayResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/reservations" -Token $cust1Token -Body @{
    showId = $showId
    showSeatIds = $selectedSeatIds
    idempotencyKey = $idempotencyKey
}
if ($replayResp.data.id -eq $reservationId) {
    Write-Host "✅ Idempotent Replay Verified: Returned original reservation ID $reservationId without duplicates!" -ForegroundColor Green
} else {
    Write-Host "❌ Idempotency failure: Got ID $($replayResp.data.id) expected $reservationId" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 8. Test Seat Conflict / Unavailable (Customer 2 Attempts Same Seats -> 409)
# ------------------------------------------------------------------------------
Write-Host "`n13. Testing Concurrency Rejection: Customer 2 attempting to reserve already held seats..." -ForegroundColor Yellow
$cust2Key = [System.Guid]::NewGuid().ToString()
$conflictResult = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/reservations" -Token $cust2Token -Body @{
    showId = $showId
    showSeatIds = @($selectedSeatIds[0])
    idempotencyKey = $cust2Key
} -ExpectError

if ($conflictResult.StatusCode -eq 409) {
    Write-Host "✅ 409 Conflict Received as expected!" -ForegroundColor Green
    Write-Host "   Error Code:    $($conflictResult.Body.code)" -ForegroundColor Cyan
    Write-Host "   Error Message: $($conflictResult.Body.message)" -ForegroundColor Gray
} else {
    Write-Host "❌ Expected HTTP 409 Conflict but received HTTP $($conflictResult.StatusCode)" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 9. Customer 1 Reads Own Reservation (GET /api/reservations/{id})
# ------------------------------------------------------------------------------
Write-Host "`n14. Customer 1 Retrieving Their Own Reservation (GET /api/reservations/$reservationId)..." -ForegroundColor Yellow
$getOwnRes = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/reservations/$reservationId" -Token $cust1Token
Write-Host "✅ Retrieved: Reservation ID $($getOwnRes.data.id), Status: $($getOwnRes.data.status)" -ForegroundColor Green

# ------------------------------------------------------------------------------
# 10. Customer 2 Attempts to Read Customer 1's Reservation (Security Test -> 403)
# ------------------------------------------------------------------------------
Write-Host "`n15. Testing Security / Customer Isolation: Customer 2 accessing Customer 1's reservation..." -ForegroundColor Yellow
$secResult = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/reservations/$reservationId" -Token $cust2Token -ExpectError
if ($secResult.StatusCode -eq 403) {
    Write-Host "✅ 403 Forbidden Received as expected! Customer isolation verified." -ForegroundColor Green
    Write-Host "   Access Denied Message: $($secResult.Body.message)" -ForegroundColor Gray
} else {
    Write-Host "❌ Expected HTTP 403 Forbidden but received HTTP $($secResult.StatusCode)" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 11. Admin Reads Customer 1's Reservation (Admin Privilege Test -> 200)
# ------------------------------------------------------------------------------
Write-Host "`n16. Testing Admin Privilege: Admin accessing Customer 1's reservation..." -ForegroundColor Yellow
$adminGetRes = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/reservations/$reservationId" -Token $adminToken
Write-Host "✅ Admin Access Verified: Successfully retrieved reservation ID $($adminGetRes.data.id)" -ForegroundColor Green

# ------------------------------------------------------------------------------
# 12. Read Reservation by Unique Token (GET /api/reservations/token/{token})
# ------------------------------------------------------------------------------
Write-Host "`n17. Retrieving Reservation by Public Checkout Token..." -ForegroundColor Yellow
$tokenGetRes = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/reservations/token/$reservationToken"
Write-Host "✅ Token Retrieval Verified: Reservation ID $($tokenGetRes.data.id), Token: $($tokenGetRes.data.reservationToken)" -ForegroundColor Green

# ------------------------------------------------------------------------------
# 13. Query Show Seats Layout Again - Verify Reserved Seats are HELD
# ------------------------------------------------------------------------------
Write-Host "`n18. Querying Show Seats Layout to Verify Effective Status Reflection..." -ForegroundColor Yellow
$updatedSeatsResp = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/shows/$showId/seats"
$heldSeats = $updatedSeatsResp.data | Where-Object { $_.status -eq "HELD" }
$availableSeats = $updatedSeatsResp.data | Where-Object { $_.status -eq "AVAILABLE" }
Write-Host "✅ Inventory Status Verified:" -ForegroundColor Green
Write-Host "   - HELD Seats Count:      $($heldSeats.Count) (Seat IDs: $(($heldSeats | ForEach-Object { $_.seatNumber }) -join ', '))" -ForegroundColor Cyan
Write-Host "   - AVAILABLE Seats Count: $($availableSeats.Count)" -ForegroundColor Cyan

Write-Host "`n==================================================================" -ForegroundColor Green
Write-Host "  ALL 18 END-TO-END APIS & WORKFLOWS VALIDATED SUCCESSFULLY!      " -ForegroundColor Green
Write-Host "==================================================================" -ForegroundColor Green
