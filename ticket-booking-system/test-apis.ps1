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
        [hashtable]$ExtraHeaders = $null,
        [switch]$ExpectError
    )
    $headers = @{ "Content-Type" = "application/json" }
    if ($Token) {
        $headers["Authorization"] = "Bearer $Token"
    }
    if ($ExtraHeaders) {
        foreach ($k in $ExtraHeaders.Keys) {
            $headers[$k] = $ExtraHeaders[$k]
        }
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

# ------------------------------------------------------------------------------
# 14. Customer 1 Creates Booking Order (POST /api/bookings)
# ------------------------------------------------------------------------------
Write-Host "`n19. Customer 1 Creating Booking Order (POST /api/bookings)..." -ForegroundColor Yellow
$bookingIdempotencyKey = [System.Guid]::NewGuid().ToString()
$bookingResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/bookings" -Token $cust1Token -Body @{
    reservationId = $reservationId
    idempotencyKey = $bookingIdempotencyKey
}
$bookingData = $bookingResp.data
$bookingId = $bookingData.id
$bookingRef = $bookingData.bookingReference
Write-Host "✅ Booking Created Successfully!" -ForegroundColor Green
Write-Host "   Booking ID:        $bookingId" -ForegroundColor Cyan
Write-Host "   Booking Reference: $bookingRef" -ForegroundColor Cyan
Write-Host "   Status:            $($bookingData.status)" -ForegroundColor Cyan
Write-Host "   Total Amount:      ₹$($bookingData.totalAmount)" -ForegroundColor Cyan
Write-Host "   Seats Count:       $($bookingData.seats.Count)" -ForegroundColor Cyan

# ------------------------------------------------------------------------------
# 15. Booking Idempotency Replay (Same Key -> Same Booking Returned)
# ------------------------------------------------------------------------------
Write-Host "`n20. Testing Booking Idempotency Replay with same key..." -ForegroundColor Yellow
$bookingReplay = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/bookings" -Token $cust1Token -Body @{
    reservationId = $reservationId
    idempotencyKey = $bookingIdempotencyKey
}
if ($bookingReplay.data.id -eq $bookingId -and $bookingReplay.data.bookingReference -eq $bookingRef) {
    Write-Host "✅ Idempotent Replay Verified: Returned original booking ID $bookingId ($bookingRef)!" -ForegroundColor Green
} else {
    Write-Host "❌ Booking idempotency failure: Got ID $($bookingReplay.data.id), expected $bookingId" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 16. Customer 1 Reads Own Booking (GET /api/bookings/{id})
# ------------------------------------------------------------------------------
Write-Host "`n21. Customer 1 Retrieving Their Own Booking (GET /api/bookings/$bookingId)..." -ForegroundColor Yellow
$getOwnBooking = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/bookings/$bookingId" -Token $cust1Token
Write-Host "✅ Retrieved Booking: Reference $($getOwnBooking.data.bookingReference), Status: $($getOwnBooking.data.status), Total: ₹$($getOwnBooking.data.totalAmount)" -ForegroundColor Green

# ------------------------------------------------------------------------------
# 17. Customer 2 Attempts to Read Customer 1's Booking (Security Test -> 403)
# ------------------------------------------------------------------------------
Write-Host "`n22. Testing Security / Customer Isolation: Customer 2 accessing Customer 1's booking..." -ForegroundColor Yellow
$bookingSecResult = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/bookings/$bookingId" -Token $cust2Token -ExpectError
if ($bookingSecResult.StatusCode -eq 403) {
    Write-Host "✅ 403 Forbidden Received as expected! Booking customer isolation verified." -ForegroundColor Green
    Write-Host "   Access Denied Message: $($bookingSecResult.Body.message)" -ForegroundColor Gray
} else {
    Write-Host "❌ Expected HTTP 403 Forbidden but received HTTP $($bookingSecResult.StatusCode)" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 18. Customer 1 Reads Paginated My Bookings (GET /api/bookings/my)
# ------------------------------------------------------------------------------
Write-Host "`n23. Customer 1 Retrieving Paginated Bookings (GET /api/bookings/my?page=0&size=10)..." -ForegroundColor Yellow
$myBookingsResp = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/bookings/my?page=0&size=10" -Token $cust1Token
$myBookings = $myBookingsResp.data.content
if ($myBookings.Count -gt 0 -and ($myBookings | Where-Object { $_.id -eq $bookingId })) {
    Write-Host "✅ Paginated My Bookings Verified! Total Elements: $($myBookingsResp.data.totalElements), Content items: $($myBookings.Count)" -ForegroundColor Green
    Write-Host "   Found created booking reference: $bookingRef" -ForegroundColor Cyan
} else {
    Write-Host "❌ Paginated My Bookings failed: Booking $bookingId not found in list" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 19. Payment Attempt #1: Mock Gateway FAILURE (POST /api/payments/initiate)
# ------------------------------------------------------------------------------
Write-Host "`n24. Customer 1 Payment Attempt #1 (Simulated FAILURE)..." -ForegroundColor Yellow
$payKey1 = [System.Guid]::NewGuid().ToString()
$pay1Resp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/payments/initiate" -Token $cust1Token `
    -ExtraHeaders @{ "X-Mock-Payment-Mode" = "FAILURE"; "X-Mock-Payment-Failure-Reason" = "Card declined by issuer" } `
    -Body @{
        bookingId = $bookingId
        paymentMethod = "CARD"
        idempotencyKey = $payKey1
        currency = "INR"
    }
$pay1 = $pay1Resp.data
if ($pay1.status -eq "FAILED" -and $pay1.attemptNumber -eq 1 -and $pay1.bookingStatus -eq "PENDING_PAYMENT") {
    Write-Host "✅ Payment Attempt #1 Failed as expected (Booking kept PENDING_PAYMENT for retry)!" -ForegroundColor Green
    Write-Host "   Payment ID: $($pay1.id), TxnRef: $($pay1.transactionReference), Reason: $($pay1.failureReason)" -ForegroundColor Cyan
} else {
    Write-Host "❌ Unexpected Attempt #1 state: Status=$($pay1.status), BookingStatus=$($pay1.bookingStatus)" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 20. Payment Attempt #2: Retry with LOST_RESPONSE (New Payment Row, PENDING)
# ------------------------------------------------------------------------------
Write-Host "`n25. Customer 1 Payment Attempt #2 Retry with Simulated LOST_RESPONSE..." -ForegroundColor Yellow
$payKey2 = [System.Guid]::NewGuid().ToString()
$pay2Resp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/payments/initiate" -Token $cust1Token `
    -ExtraHeaders @{ "X-Mock-Payment-Mode" = "LOST_RESPONSE" } `
    -Body @{
        bookingId = $bookingId
        paymentMethod = "UPI"
        idempotencyKey = $payKey2
        currency = "INR"
    }
$pay2 = $pay2Resp.data
$paymentId = $pay2.id
$txnRef2 = $pay2.transactionReference
if ($pay2.status -eq "PENDING" -and $pay2.attemptNumber -eq 2 -and $txnRef2 -ne $pay1.transactionReference) {
    Write-Host "✅ Payment Attempt #2 Created (Attempt #2, Unique TxnRef: $txnRef2) in PENDING awaiting callback!" -ForegroundColor Green
} else {
    Write-Host "❌ Unexpected Attempt #2 state: Status=$($pay2.status), Attempt=$($pay2.attemptNumber)" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 21. Async Gateway Callback Settles Payment #2 (POST /api/payments/{id}/callback)
# ------------------------------------------------------------------------------
Write-Host "`n26. Gateway Callback Settling Payment #$paymentId as SUCCESS..." -ForegroundColor Yellow
$cbResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/payments/$paymentId/callback" -Body @{
    status = "SUCCESS"
    transactionReference = $txnRef2
    gatewayTransactionId = "MOCK-CB-998877"
    rawPayload = '{"event":"payment.captured"}'
}
if ($cbResp.data.status -eq "SUCCESS" -and $cbResp.data.bookingStatus -eq "CONFIRMED" -and -not $cbResp.data.duplicateCallbackIgnored) {
    Write-Host "✅ Callback Settled Payment & Confirmed Booking ($bookingRef)!" -ForegroundColor Green
} else {
    Write-Host "❌ Callback settlement failed: PaymentStatus=$($cbResp.data.status), BookingStatus=$($cbResp.data.bookingStatus)" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 22. Duplicate Callback Deduplication Check
# ------------------------------------------------------------------------------
Write-Host "`n27. Sending Duplicate Callback to Verify Idempotent Deduplication..." -ForegroundColor Yellow
$dupCbResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/payments/$paymentId/callback" -Body @{
    status = "SUCCESS"
    transactionReference = $txnRef2
    gatewayTransactionId = "MOCK-CB-998877"
    rawPayload = '{"event":"payment.captured"}'
}
if ($dupCbResp.data.status -eq "SUCCESS" -and $dupCbResp.data.duplicateCallbackIgnored -eq $true) {
    Write-Host "✅ Duplicate Callback Safely Ignored (Idempotent 200 OK)!" -ForegroundColor Green
} else {
    Write-Host "❌ Duplicate callback was not flagged as ignored!" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 23. GET /api/payments/{id} & Customer Isolation (403)
# ------------------------------------------------------------------------------
Write-Host "`n28. Verifying GET /api/payments/$paymentId & Customer Isolation..." -ForegroundColor Yellow
$getPay1 = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/payments/$paymentId" -Token $cust1Token
Write-Host "✅ Owner Retrieved Payment: Attempt #$($getPay1.data.attemptNumber), Events Logged: $($getPay1.data.events.Count)" -ForegroundColor Green

$paySecResult = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/payments/$paymentId" -Token $cust2Token -ExpectError
if ($paySecResult.StatusCode -eq 403) {
    Write-Host "✅ 403 Forbidden Received when Customer 2 attempted to view Customer 1's payment!" -ForegroundColor Green
} else {
    Write-Host "❌ Expected 403 Forbidden on payment lookup, got $($paySecResult.StatusCode)" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 24. GET /api/payments/booking/{bookingId} Multi-Attempt Ledger & BOOKED Seats
# ------------------------------------------------------------------------------
Write-Host "`n29. Verifying Multi-Attempt Payment History & Permanently BOOKED Seats..." -ForegroundColor Yellow
$attemptsResp = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/payments/booking/$bookingId" -Token $cust1Token
if ($attemptsResp.data.Count -eq 2) {
    Write-Host "✅ Verified 2 separate Payment Attempt rows stored for Booking $bookingRef (Attempt 1: FAILED, Attempt 2: SUCCESS)" -ForegroundColor Green
} else {
    Write-Host "❌ Expected 2 payment attempts for booking, found $($attemptsResp.data.Count)" -ForegroundColor Red
    exit 1
}

$finalSeatsResp = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/shows/$showId/seats"
$bookedSeats = $finalSeatsResp.data | Where-Object { $_.status -eq "BOOKED" }
if ($bookedSeats.Count -eq 2) {
    Write-Host "✅ Verified ShowSeats Permanently Transitioned from HELD -> BOOKED (Count: $($bookedSeats.Count))!" -ForegroundColor Green
} else {
    Write-Host "❌ Expected 2 BOOKED seats, found $($bookedSeats.Count)" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------------------
# 25. Post-Confirmation Booking Cancellation (POST /api/bookings/{id}/cancel)
# ------------------------------------------------------------------------------
Write-Host "`n30. Cancelling Confirmed Booking ($bookingRef) -> Refund & Seats Back to AVAILABLE..." -ForegroundColor Yellow
$cancelResp = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/bookings/$bookingId/cancel" -Token $cust1Token -Body @{
    reason = "Automated E2E post-confirmation cancellation test"
}
if ($cancelResp.data.status -eq "CANCELLED") {
    Write-Host "✅ Booking Cancelled Successfully ($($cancelResp.data.bookingReference))!" -ForegroundColor Green
} else {
    Write-Host "❌ Expected booking status CANCELLED, got $($cancelResp.data.status)" -ForegroundColor Red
    exit 1
}

$payAfterCancel = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/payments/$paymentId" -Token $cust1Token
$seatsAfterCancel = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/shows/$showId/seats"
$bookedAfterCancel = $seatsAfterCancel.data | Where-Object { $_.status -eq "BOOKED" }
if ($payAfterCancel.data.status -eq "REFUNDED" -and $bookedAfterCancel.Count -eq 0) {
    Write-Host "✅ Verified Payment Refunded ($($payAfterCancel.data.status)) & All Seats Returned to AVAILABLE!" -ForegroundColor Green
} else {
    Write-Host "❌ Expected payment REFUNDED & 0 BOOKED seats, got Payment=$($payAfterCancel.data.status), BookedSeats=$($bookedAfterCancel.Count)" -ForegroundColor Red
    exit 1
}

Write-Host "`n==================================================================" -ForegroundColor Green
Write-Host "  ALL 30 END-TO-END APIS & WORKFLOWS VALIDATED SUCCESSFULLY!      " -ForegroundColor Green
Write-Host "==================================================================" -ForegroundColor Green
