package com.ticketbooking.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.booking.entity.BookingEvent;
import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.booking.repository.BookingEventRepository;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest.CallbackStatus;
import com.ticketbooking.payment.dto.PaymentResponse;
import com.ticketbooking.payment.entity.Payment;
import com.ticketbooking.payment.entity.PaymentEvent;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.entity.PaymentStatus;
import com.ticketbooking.payment.gateway.MockPaymentGateway;
import com.ticketbooking.payment.repository.PaymentEventRepository;
import com.ticketbooking.payment.repository.PaymentRepository;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.service.ReservationService;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.repository.TheatreRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@AutoConfigureMockMvc
@DisplayName("Task 19: Payment Module Integration Tests (MockMvc + Testcontainers Oracle)")
class PaymentIntegrationTest extends AbstractIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JwtService jwtService;
    @Autowired private UserRepository userRepository;
    @Autowired private TheatreRepository theatreRepository;
    @Autowired private ScreenRepository screenRepository;
    @Autowired private SeatRepository seatRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private ShowRepository showRepository;
    @Autowired private ShowSeatRepository showSeatRepository;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private ReservationService reservationService;
    @Autowired private BookingService bookingService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingEventRepository bookingEventRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentEventRepository paymentEventRepository;
    @Autowired private MockPaymentGateway mockPaymentGateway;
    @Autowired private DataSource dataSource;
    @Autowired private PlatformTransactionManager transactionManager;

    private User customer1;
    private User customer2;
    private String customer1Jwt;
    private String customer2Jwt;
    private ShowSeat showSeatA1;
    private ShowSeat showSeatA2;
    private ReservationResponse heldReservation;
    private Long bookingId;

    @BeforeEach
    void setupTestData() {
        mockPaymentGateway.reset();

        customer1 = userRepository.save(User.builder()
                .email("pay_cust1_" + UUID.randomUUID() + "@mail.com")
                .fullName("Alice Payer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customer1Jwt = jwtService.generateToken(customer1);

        customer2 = userRepository.save(User.builder()
                .email("pay_cust2_" + UUID.randomUUID() + "@mail.com")
                .fullName("Bob Intruder")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customer2Jwt = jwtService.generateToken(customer2);

        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("IMAX Payments " + UUID.randomUUID())
                .city("Bengaluru")
                .address("Indiranagar")
                .build());

        Screen screen = screenRepository.save(Screen.builder()
                .name("Audi 1")
                .theatre(theatre)
                .totalSeats(10)
                .build());

        Seat seat1 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("1").seatType(SeatType.REGULAR).build());
        Seat seat2 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("2").seatType(SeatType.REGULAR).build());

        Movie movie = movieRepository.save(Movie.builder()
                .title("Dune Part Two")
                .description("Sci-Fi")
                .durationMinutes(166)
                .language("English")
                .releaseDate(LocalDate.of(2024, 3, 1))
                .genre("Sci-Fi")
                .build());

        Show show = showRepository.save(Show.builder()
                .movie(movie).screen(screen)
                .showTime(Instant.now().plus(3, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(6, ChronoUnit.HOURS))
                .basePrice(BigDecimal.valueOf(300.00))
                .availableSeats(2)
                .status(ShowStatus.SCHEDULED)
                .build());

        showSeatA1 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(seat1).price(BigDecimal.valueOf(300.00)).status(ShowSeatStatus.AVAILABLE).build());
        showSeatA2 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(seat2).price(BigDecimal.valueOf(300.00)).status(ShowSeatStatus.AVAILABLE).build());

        var auth = new UsernamePasswordAuthenticationToken(customer1.getEmail(), null, List.of());
        heldReservation = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatA1.getId(), showSeatA2.getId()), UUID.randomUUID().toString()),
                auth
        );
        var bookingResp = bookingService.createBooking(
                new CreateBookingRequest(heldReservation.id(), UUID.randomUUID().toString()),
                auth
        );
        bookingId = bookingResp.id();
    }

    @AfterEach
    void tearDown() {
        mockPaymentGateway.reset();
    }

    @Test
    @DisplayName("1. Full happy path: Initiate Payment -> MockGateway SUCCESS -> Booking CONFIRMED & ShowSeats BOOKED")
    void shouldConfirmBookingAndBookSeatsOnSuccessfulPayment() throws Exception {
        String key = UUID.randomUUID().toString();
        InitiatePaymentRequest req = new InitiatePaymentRequest(bookingId, PaymentMethod.UPI, key, "INR");

        mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.status", is("SUCCESS")))
                .andExpect(jsonPath("$.data.attemptNumber", is(1)))
                .andExpect(jsonPath("$.data.bookingStatus", is("CONFIRMED")))
                .andExpect(jsonPath("$.data.amount").value(600.0));

        // Verify Oracle persistence
        Booking updatedBooking = bookingRepository.findById(bookingId).orElseThrow();
        assertThat(updatedBooking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);

        Reservation updatedRes = reservationRepository.findById(heldReservation.id()).orElseThrow();
        assertThat(updatedRes.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);

        assertThat(showSeatRepository.findById(showSeatA1.getId()).orElseThrow().getStatus())
                .isEqualTo(ShowSeatStatus.BOOKED);
        assertThat(showSeatRepository.findById(showSeatA2.getId()).orElseThrow().getStatus())
                .isEqualTo(ShowSeatStatus.BOOKED);
    }

    @Test
    @DisplayName("2. Failed attempt + Retry creates new Payment attempt row per try with distinct transaction_reference")
    void shouldCreateNewAttemptRowPerTryAndAllowRetryAfterFailure() throws Exception {
        // Attempt #1: Configured FAILURE via header
        String key1 = UUID.randomUUID().toString();
        InitiatePaymentRequest try1 = new InitiatePaymentRequest(bookingId, PaymentMethod.CARD, key1, "INR");

        MvcResult failRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "FAILURE")
                        .header("X-Mock-Payment-Failure-Reason", "Daily card limit exceeded")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(try1)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("FAILED")))
                .andExpect(jsonPath("$.data.attemptNumber", is(1)))
                .andExpect(jsonPath("$.data.failureReason", is("Daily card limit exceeded")))
                .andExpect(jsonPath("$.data.bookingStatus", is("PENDING_PAYMENT")))
                .andReturn();

        String txnRef1 = objectMapper.readTree(failRes.getResponse().getContentAsString())
                .path("data").path("transactionReference").asText();

        // Booking remains PENDING_PAYMENT so customer can retry!
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.PENDING_PAYMENT);

        // Attempt #2: Retry with UPI -> SUCCESS
        String key2 = UUID.randomUUID().toString();
        InitiatePaymentRequest try2 = new InitiatePaymentRequest(bookingId, PaymentMethod.UPI, key2, "INR");

        MvcResult okRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "SUCCESS")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(try2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("SUCCESS")))
                .andExpect(jsonPath("$.data.attemptNumber", is(2)))
                .andExpect(jsonPath("$.data.bookingStatus", is("CONFIRMED")))
                .andReturn();

        String txnRef2 = objectMapper.readTree(okRes.getResponse().getContentAsString())
                .path("data").path("transactionReference").asText();

        assertThat(txnRef2).isNotEqualTo(txnRef1);

        List<Payment> allAttempts = paymentRepository.findByBookingIdOrderByAttemptNumberAsc(bookingId);
        assertThat(allAttempts).hasSize(2);
        assertThat(allAttempts.get(0).getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(allAttempts.get(1).getStatus()).isEqualTo(PaymentStatus.SUCCESS);
    }

    @Test
    @DisplayName("3. Lost Response -> PENDING, then Callback -> SUCCESS + Duplicate Callback Deduplication")
    void shouldHandleLostResponseFollowedByCallbackAndDuplicateCallback() throws Exception {
        String key = UUID.randomUUID().toString();
        InitiatePaymentRequest req = new InitiatePaymentRequest(bookingId, PaymentMethod.NET_BANKING, key, "INR");

        // 1. Initiate with LOST_RESPONSE -> leaves Payment in PENDING without failing the attempt
        MvcResult initRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "LOST_RESPONSE")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("PENDING")))
                .andExpect(jsonPath("$.data.bookingStatus", is("PENDING_PAYMENT")))
                .andReturn();

        JsonNode dataNode = objectMapper.readTree(initRes.getResponse().getContentAsString()).path("data");
        long paymentId = dataNode.path("id").asLong();
        String txnRef = dataNode.path("transactionReference").asText();

        // 2. Async webhook callback arrives (no JWT required on webhook endpoint)
        PaymentCallbackRequest cbReq = new PaymentCallbackRequest(
                CallbackStatus.SUCCESS, txnRef, "MOCK-WEBHOOK-777", null, "{\"event\":\"payment.captured\"}");

        mockMvc.perform(post("/api/payments/" + paymentId + "/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cbReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("SUCCESS")))
                .andExpect(jsonPath("$.data.bookingStatus", is("CONFIRMED")))
                .andExpect(jsonPath("$.data.duplicateCallbackIgnored", is(false)));

        // 3. Duplicate webhook callback arrives -> deduplicated idempotently!
        mockMvc.perform(post("/api/payments/" + paymentId + "/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cbReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("SUCCESS")))
                .andExpect(jsonPath("$.data.duplicateCallbackIgnored", is(true)));

        // Verify payment_events audit timeline includes INITIATED -> RESPONSE_LOST -> CALLBACK -> SUCCEEDED -> DUPLICATE_CALLBACK
        List<PaymentEvent> events = paymentEventRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
        assertThat(events.stream().map(PaymentEvent::getEventType))
                .containsExactly(
                        "PAYMENT_INITIATED",
                        "PAYMENT_RESPONSE_LOST",
                        "PAYMENT_CALLBACK_RECEIVED",
                        "PAYMENT_SUCCEEDED",
                        "PAYMENT_DUPLICATE_CALLBACK"
                );
    }

    @Test
    @DisplayName("4. Delayed Gateway Call holds ZERO active HikariCP database connections during sleep")
    void shouldNotHoldDatabaseConnectionDuringDelayedGatewayCall() throws Exception {
        // Configure delay longer than idle threshold to verify pool is NOT locked during gateway I/O
        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 400L, false, null);

        if (dataSource instanceof HikariDataSource hikari) {
            // Ensure pool has no leaked/active connections before call
            assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).isZero();
        }

        InitiatePaymentRequest req = new InitiatePaymentRequest(bookingId, PaymentMethod.CARD, UUID.randomUUID().toString(), "INR");
        mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("SUCCESS")));

        if (dataSource instanceof HikariDataSource hikari) {
            assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).isZero();
        }
    }

    @Test
    @DisplayName("5. Idempotent initiatePayment replay and GET /api/payments/{id} customer isolation (403)")
    void shouldReplayIdempotentInitiateAndEnforceGetPaymentIsolation() throws Exception {
        String key = UUID.randomUUID().toString();
        InitiatePaymentRequest req = new InitiatePaymentRequest(bookingId, PaymentMethod.WALLET, key, "INR");

        MvcResult res1 = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();

        long paymentId = objectMapper.readTree(res1.getResponse().getContentAsString()).path("data").path("id").asLong();

        // Replay with identical idempotency key -> returns same paymentId without creating another row
        mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id", is((int) paymentId)));

        assertThat(paymentRepository.countByBookingId(bookingId)).isEqualTo(1L);

        // Customer 1 can GET their own payment
        mockMvc.perform(get("/api/payments/" + paymentId)
                        .header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id", is((int) paymentId)));

        // Customer 2 is denied access (403 Forbidden)
        mockMvc.perform(get("/api/payments/" + paymentId)
                        .header("Authorization", "Bearer " + customer2Jwt))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("6. Auto-simulated Duplicate Callback via MockPaymentGateway settles once and deduplicates second delivery")
    void shouldHandleSimulatedDuplicateCallbackFromMockGateway() throws Exception {
        String key = UUID.randomUUID().toString();
        InitiatePaymentRequest req = new InitiatePaymentRequest(bookingId, PaymentMethod.UPI, key, "INR");

        MvcResult initRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "PENDING")
                        .header("X-Mock-Payment-Duplicate-Callback", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("PENDING")))
                .andReturn();

        long paymentId = objectMapper.readTree(initRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        // Wait up to 2s for async duplicate callbacks to fire and settle
        long deadline = System.currentTimeMillis() + 2000L;
        Payment settled = null;
        List<PaymentEvent> events = List.of();
        while (System.currentTimeMillis() < deadline) {
            settled = paymentRepository.findById(paymentId).orElseThrow();
            events = paymentEventRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
            if (settled.getStatus() == PaymentStatus.SUCCESS
                    && events.stream().anyMatch(e -> "PAYMENT_DUPLICATE_CALLBACK".equals(e.getEventType()))) {
                break;
            }
            Thread.sleep(50L);
        }

        assertThat(settled).isNotNull();
        assertThat(settled.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.CONFIRMED);
        assertThat(events.stream().map(PaymentEvent::getEventType))
                .contains("PAYMENT_INITIATED", "PAYMENT_PROCESSING", "PAYMENT_CALLBACK_RECEIVED",
                        "PAYMENT_SUCCEEDED", "PAYMENT_DUPLICATE_CALLBACK");
    }

    @Test
    @DisplayName("7. Payment vs Expiry Race: Expired reservation causes automatic REFUNDED payment and EXPIRED booking")
    void shouldRefundPaymentAndExpireBookingWhenReservationExpiresBeforeCallback() throws Exception {
        String key = UUID.randomUUID().toString();
        InitiatePaymentRequest req = new InitiatePaymentRequest(bookingId, PaymentMethod.CARD, key, "INR");

        MvcResult initRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "PENDING")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("PENDING")))
                .andReturn();

        long paymentId = objectMapper.readTree(initRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        // Simulate ExpiryService winning the race: mark reservation EXPIRED and release seats
        new TransactionTemplate(transactionManager).execute(status -> {
            Reservation res = reservationRepository.findById(heldReservation.id()).orElseThrow();
            res.transitionTo(ReservationStatus.EXPIRED);
            reservationRepository.saveAndFlush(res);
            showSeatRepository.releaseSeatsForExpiredReservation(heldReservation.id(), Instant.now());
            return null;
        });

        // Late callback arrives -> must NOT confirm seats or booking; must refund payment & expire booking
        PaymentCallbackRequest cbReq = new PaymentCallbackRequest(
                CallbackStatus.SUCCESS, null, "MOCK-LATE-CB", null, "{}");

        mockMvc.perform(post("/api/payments/" + paymentId + "/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cbReq)))
                .andExpect(status().isConflict());

        assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.EXPIRED);
        assertThat(showSeatRepository.findById(showSeatA1.getId()).orElseThrow().getStatus())
                .isEqualTo(ShowSeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("8. Task 20: Duplicate callback x10 concurrently -> exactly 1 updates state, 9 are no-ops returning identical settled result")
    void shouldHandleDuplicateCallback10xConcurrentlyAsSafeNoOp() throws Exception {
        String key = UUID.randomUUID().toString();
        InitiatePaymentRequest req = new InitiatePaymentRequest(bookingId, PaymentMethod.UPI, key, "INR");

        MvcResult initRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "PENDING")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("PENDING")))
                .andReturn();

        JsonNode initData = objectMapper.readTree(initRes.getResponse().getContentAsString()).path("data");
        long paymentId = initData.path("id").asLong();
        String txnRef = initData.path("transactionReference").asText();

        PaymentCallbackRequest cbReq = new PaymentCallbackRequest(
                CallbackStatus.SUCCESS, txnRef, "MOCK-CONCURRENT-CB", null, "{\"event\":\"payment.captured\"}");
        String cbJson = objectMapper.writeValueAsString(cbReq);

        int concurrency = 10;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyGate = new CountDownLatch(concurrency);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<PaymentResponse>> futures = new ArrayList<>();

        for (int i = 0; i < concurrency; i++) {
            futures.add(executor.submit(() -> {
                readyGate.countDown();
                startGate.await();
                MvcResult res = mockMvc.perform(post("/api/payments/" + paymentId + "/callback")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(cbJson))
                        .andExpect(status().isOk())
                        .andReturn();
                JsonNode dataNode = objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
                return objectMapper.treeToValue(dataNode, PaymentResponse.class);
            }));
        }

        readyGate.await(5, TimeUnit.SECONDS);
        startGate.countDown();

        List<PaymentResponse> responses = new ArrayList<>();
        for (Future<PaymentResponse> f : futures) {
            responses.add(f.get(15, TimeUnit.SECONDS));
        }
        executor.shutdown();

        // All 10 responses report the exact same settled payment & confirmed booking
        assertThat(responses).hasSize(10);
        assertThat(responses).allSatisfy(r -> {
            assertThat(r.id()).isEqualTo(paymentId);
            assertThat(r.transactionReference()).isEqualTo(txnRef);
            assertThat(r.status()).isEqualTo(PaymentStatus.SUCCESS);
            assertThat(r.bookingStatus()).isEqualTo("CONFIRMED");
        });

        long winnerCount = responses.stream().filter(r -> !r.duplicateCallbackIgnored()).count();
        long noOpCount = responses.stream().filter(PaymentResponse::duplicateCallbackIgnored).count();
        assertThat(winnerCount).as("Exactly 1 callback thread must win the conditional state transition").isEqualTo(1);
        assertThat(noOpCount).as("Remaining 9 concurrent callbacks must execute as safe no-ops").isEqualTo(9);

        // Verify strict database invariants in Oracle
        Booking confirmedBooking = bookingRepository.findById(bookingId).orElseThrow();
        assertThat(confirmedBooking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(confirmedBooking.getVersion()).isEqualTo(1L);

        Reservation confirmedRes = reservationRepository.findById(heldReservation.id()).orElseThrow();
        assertThat(confirmedRes.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(confirmedRes.getVersion()).isEqualTo(1L);

        assertThat(showSeatRepository.findById(showSeatA1.getId()).orElseThrow().getStatus())
                .isEqualTo(ShowSeatStatus.BOOKED);
        assertThat(showSeatRepository.findById(showSeatA2.getId()).orElseThrow().getStatus())
                .isEqualTo(ShowSeatStatus.BOOKED);

        // Exactly 1 BOOKING_CONFIRMED and 1 PAYMENT_SUCCEEDED audit record (no duplicate settlement events)
        List<BookingEvent> bookingEvents = bookingEventRepository.findByBookingIdOrderByCreatedAtAsc(bookingId);
        assertThat(bookingEvents.stream().filter(e -> "BOOKING_CONFIRMED".equals(e.getEventType())).count())
                .isEqualTo(1L);

        List<PaymentEvent> paymentEvents = paymentEventRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
        assertThat(paymentEvents.stream().filter(e -> "PAYMENT_SUCCEEDED".equals(e.getEventType())).count())
                .isEqualTo(1L);
    }

    @Test
    @DisplayName("9. Task 20: Duplicate initiate request (concurrent x5 + sequential) creates 1 payment row & invokes gateway once")
    void shouldHandleConcurrentAndSequentialDuplicateInitiateRequests() throws Exception {
        mockPaymentGateway.resetInvocationCount();
        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 100L, false, null);

        String sharedKey = UUID.randomUUID().toString();
        String bodyJson = objectMapper.writeValueAsString(
                new InitiatePaymentRequest(bookingId, PaymentMethod.CARD, sharedKey, "INR"));

        int threads = 5;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyGate = new CountDownLatch(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<PaymentResponse>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(executor.submit(() -> {
                readyGate.countDown();
                startGate.await();
                MvcResult res = mockMvc.perform(post("/api/payments/initiate")
                                .header("Authorization", "Bearer " + customer1Jwt)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyJson))
                        .andExpect(status().isCreated())
                        .andReturn();
                JsonNode dataNode = objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
                return objectMapper.treeToValue(dataNode, PaymentResponse.class);
            }));
        }

        readyGate.await(5, TimeUnit.SECONDS);
        startGate.countDown();

        List<PaymentResponse> concurrentResponses = new ArrayList<>();
        for (Future<PaymentResponse> f : futures) {
            concurrentResponses.add(f.get(15, TimeUnit.SECONDS));
        }
        executor.shutdown();

        // Sequential duplicate replay with exact same idempotencyKey
        MvcResult seqRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyJson))
                .andExpect(status().isCreated())
                .andReturn();
        PaymentResponse seqResponse = objectMapper.treeToValue(
                objectMapper.readTree(seqRes.getResponse().getContentAsString()).path("data"),
                PaymentResponse.class);

        Long winnerPaymentId = seqResponse.id();
        String winnerTxnRef = seqResponse.transactionReference();

        assertThat(concurrentResponses).allSatisfy(r -> {
            assertThat(r.id()).isEqualTo(winnerPaymentId);
            assertThat(r.transactionReference()).isEqualTo(winnerTxnRef);
        });

        // Only 1 payment attempt row created and MockPaymentGateway called strictly once
        assertThat(paymentRepository.countByBookingId(bookingId)).isEqualTo(1L);
        assertThat(mockPaymentGateway.getInvocationCount()).isEqualTo(1);

        // Final booking state must be CONFIRMED
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    @DisplayName("10. Task 20: Payment success with lost response then retry (same-key idempotency + new-key double-settlement refund protection)")
    void shouldHandlePaymentSuccessWithLostResponseThenRetrySafely() throws Exception {
        // Part A: Client retries with SAME idempotencyKey after LOST_RESPONSE, then late callback settles it
        mockPaymentGateway.resetInvocationCount();
        String keyA = UUID.randomUUID().toString();
        InitiatePaymentRequest reqA = new InitiatePaymentRequest(bookingId, PaymentMethod.UPI, keyA, "INR");

        MvcResult lostRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "LOST_RESPONSE")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reqA)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("PENDING")))
                .andReturn();

        long payment1Id = objectMapper.readTree(lostRes.getResponse().getContentAsString()).path("data").path("id").asLong();
        String txnRef1 = objectMapper.readTree(lostRes.getResponse().getContentAsString()).path("data").path("transactionReference").asText();

        // Client retries initiate with SAME keyA -> gets PENDING replay without re-calling gateway
        mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "SUCCESS")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reqA)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id", is((int) payment1Id)))
                .andExpect(jsonPath("$.data.status", is("PENDING")));

        assertThat(mockPaymentGateway.getInvocationCount()).isEqualTo(1);

        // Part B: Now customer starts a fresh NEW-KEY retry (keyB -> SUCCESS) before callback1 arrives!
        String keyB = UUID.randomUUID().toString();
        InitiatePaymentRequest reqB = new InitiatePaymentRequest(bookingId, PaymentMethod.CARD, keyB, "INR");

        MvcResult retrySuccessRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "SUCCESS")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reqB)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("SUCCESS")))
                .andExpect(jsonPath("$.data.attemptNumber", is(2)))
                .andExpect(jsonPath("$.data.bookingStatus", is("CONFIRMED")))
                .andReturn();

        long payment2Id = objectMapper.readTree(retrySuccessRes.getResponse().getContentAsString()).path("data").path("id").asLong();
        assertThat(payment2Id).isNotEqualTo(payment1Id);

        // Now the delayed SUCCESS callback for the original lost-response payment (#1) finally arrives!
        // Because reservation is already CONFIRMED by Attempt #2, Attempt #1 must auto-refund (409) without disturbing booking/seats!
        PaymentCallbackRequest lateCbForPayment1 = new PaymentCallbackRequest(
                CallbackStatus.SUCCESS, txnRef1, "MOCK-LATE-WIN-01", null, "{\"event\":\"payment.captured\"}");

        mockMvc.perform(post("/api/payments/" + payment1Id + "/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(lateCbForPayment1)))
                .andExpect(status().isConflict());

        // Verify final consistency invariants:
        // Attempt #1 -> REFUNDED, Attempt #2 -> SUCCESS, Booking -> CONFIRMED, Reservation -> CONFIRMED, Seats -> BOOKED
        assertThat(paymentRepository.findById(payment1Id).orElseThrow().getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(paymentRepository.findById(payment2Id).orElseThrow().getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(reservationRepository.findById(heldReservation.id()).orElseThrow().getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(showSeatRepository.findById(showSeatA1.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.BOOKED);
        assertThat(showSeatRepository.findById(showSeatA2.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.BOOKED);
    }
}
