package com.ticketbooking.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.booking.dto.CancelBookingRequest;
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
import com.ticketbooking.payment.entity.Payment;
import com.ticketbooking.payment.entity.PaymentEvent;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.entity.PaymentRefund;
import com.ticketbooking.payment.entity.PaymentRefundStatus;
import com.ticketbooking.payment.entity.PaymentStatus;
import com.ticketbooking.payment.gateway.MockPaymentGateway;
import com.ticketbooking.payment.gateway.PaymentGatewayResult.GatewayOutcome;
import com.ticketbooking.payment.repository.PaymentEventRepository;
import com.ticketbooking.payment.repository.PaymentRefundRepository;
import com.ticketbooking.payment.repository.PaymentRepository;
import com.ticketbooking.payment.service.PaymentReconciliationService;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@AutoConfigureMockMvc
@DisplayName("Task 21: Compensation (REFUND_REQUIRED), Reconciliation Job & Post-Confirmation Cancellation")
class Task21CompensationReconciliationCancellationIntegrationTest extends AbstractIntegrationTest {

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
    @Autowired private PaymentRefundRepository paymentRefundRepository;
    @Autowired private PaymentReconciliationService paymentReconciliationService;
    @Autowired private MockPaymentGateway mockPaymentGateway;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbcTemplate;

    private User customer1;
    private User customer2;
    private String customer1Jwt;
    private String customer2Jwt;
    private Show show;
    private Screen screen;
    private ShowSeat showSeatA1;
    private ShowSeat showSeatA2;
    private ReservationResponse heldReservation;
    private Long bookingId;

    @BeforeEach
    void setupTestData() {
        mockPaymentGateway.reset();

        customer1 = userRepository.save(User.builder()
                .email("t21_cust1_" + UUID.randomUUID() + "@mail.com")
                .fullName("Alice Compensated")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customer1Jwt = jwtService.generateToken(customer1);

        customer2 = userRepository.save(User.builder()
                .email("t21_cust2_" + UUID.randomUUID() + "@mail.com")
                .fullName("Bob Contender")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customer2Jwt = jwtService.generateToken(customer2);

        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("PVR Orion " + UUID.randomUUID())
                .city("Bengaluru")
                .address("Rajajinagar")
                .build());

        Screen screen = screenRepository.save(Screen.builder()
                .name("Screen 2")
                .theatre(theatre)
                .totalSeats(10)
                .build());
        this.screen = screen;

        Seat seat1 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("1").seatType(SeatType.REGULAR).build());
        Seat seat2 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("2").seatType(SeatType.REGULAR).build());

        Movie movie = movieRepository.save(Movie.builder()
                .title("Oppenheimer")
                .description("Biography")
                .durationMinutes(180)
                .language("English")
                .releaseDate(LocalDate.of(2023, 7, 21))
                .genre("Drama")
                .build());

        show = showRepository.save(Show.builder()
                .movie(movie).screen(screen)
                .showTime(Instant.now().plus(4, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(7, ChronoUnit.HOURS))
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
        bookingId = bookingService.createBooking(
                new CreateBookingRequest(heldReservation.id(), UUID.randomUUID().toString()),
                auth
        ).id();
    }

    @AfterEach
    void tearDown() {
        mockPaymentGateway.reset();
    }

    @Test
    @DisplayName("1. Task 21(a): Payment success after reservation expiry -> REFUND_REQUIRED + gateway refund record + Booking EXPIRED")
    void shouldCompensateWithRefundRequiredAndExpiredBookingWhenCallbackArrivesAfterExpiry() throws Exception {
        // 1. Initiate payment in PENDING state
        MvcResult initRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "PENDING")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new InitiatePaymentRequest(bookingId, PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"))))
                .andExpect(status().isCreated())
                .andReturn();
        long paymentId = objectMapper.readTree(initRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        // 2. Reservation expires & seats return to AVAILABLE before callback arrives
        new TransactionTemplate(transactionManager).execute(status -> {
            Reservation res = reservationRepository.findById(heldReservation.id()).orElseThrow();
            res.transitionTo(ReservationStatus.EXPIRED);
            reservationRepository.saveAndFlush(res);
            showSeatRepository.releaseSeatsForExpiredReservation(heldReservation.id(), Instant.now());
            return null;
        });

        // 3. Payment SUCCESS callback arrives late -> rejected (409) & compensated!
        mockMvc.perform(post("/api/payments/" + paymentId + "/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new PaymentCallbackRequest(CallbackStatus.SUCCESS, null, "MOCK-LATE-EXP", null, "{}"))))
                .andExpect(status().isConflict());

        // Verify payment marked REFUND_REQUIRED -> compensated via gateway -> REFUNDED
        List<PaymentEvent> events = paymentEventRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
        assertThat(events.stream().map(PaymentEvent::getEventType))
                .contains("PAYMENT_REFUND_REQUIRED", "PAYMENT_REFUNDED");
        assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.REFUNDED);

        // Verify compensation record persisted in payment_refunds via MockPaymentGateway
        List<PaymentRefund> refunds = paymentRefundRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
        assertThat(refunds).hasSize(1);
        assertThat(refunds.get(0).getStatus()).isEqualTo(PaymentRefundStatus.COMPLETED);
        assertThat(refunds.get(0).getGatewayRefundId()).startsWith("MOCK-RFD-");
        assertThat(refunds.get(0).getAmount()).isEqualByComparingTo(BigDecimal.valueOf(600.00));

        // Verify Booking moved to EXPIRED and ShowSeats remain AVAILABLE
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(showSeatRepository.findById(showSeatA1.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
        assertThat(showSeatRepository.findById(showSeatA2.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("2. Task 21(a): Payment remains REFUND_REQUIRED when gateway refund temporarily fails")
    void shouldLeavePaymentInRefundRequiredWhenGatewayRefundFails() throws Exception {
        mockPaymentGateway.setRefundShouldFail(true);

        MvcResult initRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "PENDING")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new InitiatePaymentRequest(bookingId, PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"))))
                .andExpect(status().isCreated())
                .andReturn();
        long paymentId = objectMapper.readTree(initRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        new TransactionTemplate(transactionManager).execute(status -> {
            Reservation res = reservationRepository.findById(heldReservation.id()).orElseThrow();
            res.transitionTo(ReservationStatus.EXPIRED);
            reservationRepository.saveAndFlush(res);
            showSeatRepository.releaseSeatsForExpiredReservation(heldReservation.id(), Instant.now());
            return null;
        });

        mockMvc.perform(post("/api/payments/" + paymentId + "/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new PaymentCallbackRequest(CallbackStatus.SUCCESS, null, "MOCK-RFD-FAIL", null, "{}"))))
                .andExpect(status().isConflict());

        assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.REFUND_REQUIRED);
        List<PaymentRefund> refunds = paymentRefundRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
        assertThat(refunds).hasSize(1);
        assertThat(refunds.get(0).getStatus()).isEqualTo(PaymentRefundStatus.FAILED);
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus()).isEqualTo(BookingStatus.EXPIRED);
    }

    @Test
    @DisplayName("3. Task 21(a): Payment success after seat reassignment -> do not confirm, mark REFUND_REQUIRED/REFUNDED & Booking FAILED")
    void shouldCompensateAndMoveBookingToFailedWhenSeatsReassignedBeforeCallback() throws Exception {
        MvcResult initRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "PENDING")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new InitiatePaymentRequest(bookingId, PaymentMethod.UPI, UUID.randomUUID().toString(), "INR"))))
                .andExpect(status().isCreated())
                .andReturn();
        long paymentId = objectMapper.readTree(initRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        // Simulate hold_expires_at expiring on ShowSeat A1 so Customer 2 steals/reacquires Seat A1 directly
        // while Customer 1's reservation row has expires_at slightly in future (seat reassignment scenario!)
        new TransactionTemplate(transactionManager).execute(status -> {
            ShowSeat ss = showSeatRepository.findById(showSeatA1.getId()).orElseThrow();
            ss.setHoldExpiresAt(Instant.now().minusSeconds(60));
            showSeatRepository.saveAndFlush(ss);
            return null;
        });

        var cust2Auth = new UsernamePasswordAuthenticationToken(customer2.getEmail(), null, List.of());
        ReservationResponse cust2Res = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatA1.getId()), UUID.randomUUID().toString()),
                cust2Auth
        );

        // Now Customer 1's late payment callback arrives! Seat A1 now belongs to cust2Res!
        mockMvc.perform(post("/api/payments/" + paymentId + "/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new PaymentCallbackRequest(CallbackStatus.SUCCESS, null, "MOCK-REASSIGN-CB", null, "{}"))))
                .andExpect(status().isConflict());

        // Customer 1's reservation MUST NOT be confirmed, Booking moves to FAILED, refund record created!
        assertThat(reservationRepository.findById(heldReservation.id()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.HELD);
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.FAILED);
        assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);

        List<PaymentEvent> payEvents = paymentEventRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
        assertThat(payEvents.stream().map(PaymentEvent::getEventType))
                .contains("PAYMENT_REFUND_REQUIRED", "PAYMENT_REFUNDED");

        List<PaymentRefund> refunds = paymentRefundRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
        assertThat(refunds).hasSize(1);
        assertThat(refunds.get(0).getStatus()).isEqualTo(PaymentRefundStatus.COMPLETED);

        // Customer 2's reassigned seat A1 remains HELD exclusively for Customer 2!
        ShowSeat reloadedA1 = showSeatRepository.findById(showSeatA1.getId()).orElseThrow();
        assertThat(reloadedA1.getStatus()).isEqualTo(ShowSeatStatus.HELD);
        assertThat(reloadedA1.getReservationId()).isEqualTo(cust2Res.id());
    }

    @Test
    @DisplayName("4. Task 21(b): Reconciliation job finds stuck PENDING payments past timeout & settles true gateway status")
    void shouldReconcileStuckPendingPaymentsPastTimeout() throws Exception {
        // Payment 1: Stuck PENDING (LOST_RESPONSE whose true gateway status is SUCCESS)
        MvcResult lostRes1 = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "LOST_RESPONSE")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new InitiatePaymentRequest(bookingId, PaymentMethod.UPI, UUID.randomUUID().toString(), "INR"))))
                .andExpect(status().isCreated())
                .andReturn();
        long stuckSuccessId = objectMapper.readTree(lostRes1.getResponse().getContentAsString()).path("data").path("id").asLong();
        String stuckSuccessTxn = objectMapper.readTree(lostRes1.getResponse().getContentAsString()).path("data").path("transactionReference").asText();
        mockPaymentGateway.registerTrueStatus(stuckSuccessTxn, GatewayOutcome.SUCCESS);

        // Create second & third bookings for FAILED-reconciliation and fresh-unexpired-PENDING cases
        Seat seat3 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("B").seatNumber("3").seatType(SeatType.REGULAR).build());
        ShowSeat showSeatB1 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(seat3).price(BigDecimal.valueOf(300.00)).status(ShowSeatStatus.AVAILABLE).build());
        Seat seat4 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("B").seatNumber("4").seatType(SeatType.REGULAR).build());
        ShowSeat showSeatB2 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(seat4).price(BigDecimal.valueOf(300.00)).status(ShowSeatStatus.AVAILABLE).build());

        var cust2Auth = new UsernamePasswordAuthenticationToken(customer2.getEmail(), null, List.of());
        var res2 = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatB1.getId()), UUID.randomUUID().toString()), cust2Auth);
        Long booking2Id = bookingService.createBooking(
                new CreateBookingRequest(res2.id(), UUID.randomUUID().toString()), cust2Auth).id();

        var res3 = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatB2.getId()), UUID.randomUUID().toString()), cust2Auth);
        Long booking3Id = bookingService.createBooking(
                new CreateBookingRequest(res3.id(), UUID.randomUUID().toString()), cust2Auth).id();

        // Payment 2: Stuck PENDING whose true gateway status is FAILED
        MvcResult lostRes2 = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer2Jwt)
                        .header("X-Mock-Payment-Mode", "PENDING")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new InitiatePaymentRequest(booking2Id, PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"))))
                .andExpect(status().isCreated())
                .andReturn();
        long stuckFailId = objectMapper.readTree(lostRes2.getResponse().getContentAsString()).path("data").path("id").asLong();
        String stuckFailTxn = objectMapper.readTree(lostRes2.getResponse().getContentAsString()).path("data").path("transactionReference").asText();
        mockPaymentGateway.registerTrueStatus(stuckFailTxn, GatewayOutcome.FAILED);

        // Payment 3: Fresh PENDING (NOT past 30s timeout) -> should NOT be touched by reconciliation job
        MvcResult freshPendingRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer2Jwt)
                        .header("X-Mock-Payment-Mode", "PENDING")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new InitiatePaymentRequest(booking3Id, PaymentMethod.WALLET, UUID.randomUUID().toString(), "INR"))))
                .andExpect(status().isCreated())
                .andReturn();
        long freshPendingId = objectMapper.readTree(freshPendingRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        // Backdate updated_at on Payment 1 and Payment 2 past the 30s reconciliation timeout
        Timestamp oldTimestamp = Timestamp.from(Instant.now().minusSeconds(120));
        jdbcTemplate.update("UPDATE payments SET updated_at = ? WHERE id IN (?, ?)", oldTimestamp, stuckSuccessId, stuckFailId);

        // Run Reconciliation Job deterministically
        int reconciledCount = paymentReconciliationService.reconcileStuckBatch();
        assertThat(reconciledCount).isEqualTo(2);

        // Assert Payment 1 reconciled to SUCCESS -> Booking 1 CONFIRMED & Seats BOOKED
        assertThat(paymentRepository.findById(stuckSuccessId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(showSeatRepository.findById(showSeatA1.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.BOOKED);

        // Assert Payment 2 reconciled to FAILED -> Booking 2 remains PENDING_PAYMENT for retry
        assertThat(paymentRepository.findById(stuckFailId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(bookingRepository.findById(booking2Id).orElseThrow().getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);

        // Assert Payment 3 (fresh) was left untouched in PENDING
        assertThat(paymentRepository.findById(freshPendingId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    @DisplayName("5. Task 21(c): Cancellation after confirmation -> seats back to AVAILABLE, refund created, Booking CANCELLED, seats re-bookable")
    void shouldCancelConfirmedBookingReleaseSeatsAndIssueRefund() throws Exception {
        // 1. Settle Booking -> CONFIRMED & ShowSeats -> BOOKED
        MvcResult payRes = mockMvc.perform(post("/api/payments/initiate")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .header("X-Mock-Payment-Mode", "SUCCESS")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new InitiatePaymentRequest(bookingId, PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("SUCCESS")))
                .andExpect(jsonPath("$.data.bookingStatus", is("CONFIRMED")))
                .andReturn();
        long paymentId = objectMapper.readTree(payRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        assertThat(showSeatRepository.findById(showSeatA1.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.BOOKED);
        assertThat(showSeatRepository.findById(showSeatA2.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.BOOKED);
        // Available seats on show was 2 - 2 = 0 after reservation
        assertThat(showRepository.findById(show.getId()).orElseThrow().getAvailableSeats()).isEqualTo(0);

        // 2. Customer 2 cannot cancel Customer 1's booking (403 Forbidden)
        mockMvc.perform(post("/api/bookings/" + bookingId + "/cancel")
                        .header("Authorization", "Bearer " + customer2Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelBookingRequest("Not my booking"))))
                .andExpect(status().isForbidden());

        // 3. Customer 1 cancels confirmed booking -> 200 OK
        mockMvc.perform(post("/api/bookings/" + bookingId + "/cancel")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelBookingRequest("Change of plans"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("CANCELLED")));

        // Verify Booking CANCELLED, Payment REFUNDED, PaymentRefund COMPLETED, Seats back to AVAILABLE
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.REFUNDED);

        List<PaymentRefund> refunds = paymentRefundRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId);
        assertThat(refunds).hasSize(1);
        assertThat(refunds.get(0).getStatus()).isEqualTo(PaymentRefundStatus.COMPLETED);
        assertThat(refunds.get(0).getReason()).isEqualTo("Change of plans");

        ShowSeat a1After = showSeatRepository.findById(showSeatA1.getId()).orElseThrow();
        ShowSeat a2After = showSeatRepository.findById(showSeatA2.getId()).orElseThrow();
        assertThat(a1After.getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
        assertThat(a1After.getReservationId()).isNull();
        assertThat(a2After.getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
        assertThat(a2After.getReservationId()).isNull();
        assertThat(showRepository.findById(show.getId()).orElseThrow().getAvailableSeats()).isEqualTo(2);

        List<BookingEvent> bookingEvents = bookingEventRepository.findByBookingIdOrderByCreatedAtAsc(bookingId);
        assertThat(bookingEvents.stream().map(BookingEvent::getEventType))
                .contains("BOOKING_CONFIRMED", "BOOKING_CANCELLED", "BOOKING_REFUNDED");

        // 4. Duplicate cancel returns 409 Conflict
        mockMvc.perform(post("/api/bookings/" + bookingId + "/cancel")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelBookingRequest("Duplicate cancel"))))
                .andExpect(status().isConflict());

        // 5. Customer 2 can now cleanly reserve those newly freed AVAILABLE seats!
        var cust2Auth = new UsernamePasswordAuthenticationToken(customer2.getEmail(), null, List.of());
        ReservationResponse rebooked = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatA1.getId(), showSeatA2.getId()), UUID.randomUUID().toString()),
                cust2Auth
        );
        assertThat(rebooked.status()).isEqualTo(ReservationStatus.HELD);
    }
}
