package com.ticketbooking.payment;

import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.booking.dto.CancelBookingRequest;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.service.BookingCancellationService;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.gateway.MockPaymentGateway;
import com.ticketbooking.payment.gateway.PaymentGateway;
import com.ticketbooking.payment.gateway.PaymentGatewayRequest;
import com.ticketbooking.payment.gateway.PaymentGatewayResult;
import com.ticketbooking.payment.gateway.PaymentRefundRequest;
import com.ticketbooking.payment.service.PaymentReconciliationService;
import com.ticketbooking.payment.service.PaymentService;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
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
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

@Tag("integration")
@DisplayName("Task 32: Transaction Boundary Audit & Payment Gateway Lock Isolation Tests")
class TransactionBoundaryAuditIntegrationTest extends AbstractIntegrationTest {

    @Autowired private UserRepository userRepository;
    @Autowired private TheatreRepository theatreRepository;
    @Autowired private ScreenRepository screenRepository;
    @Autowired private SeatRepository seatRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private ShowRepository showRepository;
    @Autowired private ShowSeatRepository showSeatRepository;
    @Autowired private ReservationService reservationService;
    @Autowired private BookingService bookingService;
    @Autowired private BookingCancellationService bookingCancellationService;
    @Autowired private PaymentService paymentService;
    @Autowired private PaymentReconciliationService reconciliationService;
    @Autowired private MockPaymentGateway mockPaymentGateway;
    @Autowired private MeterRegistry meterRegistry;
    @Autowired private JdbcTemplate jdbcTemplate;

    @SpyBean
    private PaymentGateway paymentGateway;

    private UsernamePasswordAuthenticationToken customerAuth;
    private Show show;
    private ShowSeat showSeat1;
    private ShowSeat showSeat2;

    @BeforeEach
    void setUp() {
        reset(paymentGateway);
        mockPaymentGateway.reset();

        User customer = userRepository.save(User.builder()
                .email("txaudit_" + UUID.randomUUID() + "@mail.com")
                .fullName("Audit Customer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .enabled(true)
                .build());
        customerAuth = new UsernamePasswordAuthenticationToken(customer.getEmail(), null, List.of());

        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("IMAX Audit " + UUID.randomUUID()).city("Bengaluru").address("MG Road").build());
        Screen screen = screenRepository.save(Screen.builder()
                .name("Screen 1").theatre(theatre).totalSeats(10).build());
        Seat s1 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build());
        Seat s2 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A2").seatType(SeatType.REGULAR).build());
        Movie movie = movieRepository.save(Movie.builder()
                .title("Tenet").description("Action").durationMinutes(150)
                .language("English").releaseDate(LocalDate.of(2020, 8, 26)).genre("Sci-Fi").build());

        show = showRepository.save(Show.builder()
                .movie(movie).screen(screen)
                .showTime(Instant.now().plus(4, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(7, ChronoUnit.HOURS))
                .basePrice(new BigDecimal("350.00"))
                .availableSeats(2)
                .status(ShowStatus.SCHEDULED)
                .build());

        showSeat1 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(s1).price(new BigDecimal("350.00")).status(ShowSeatStatus.AVAILABLE).build());
        showSeat2 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(s2).price(new BigDecimal("350.00")).status(ShowSeatStatus.AVAILABLE).build());
    }

    @AfterEach
    void tearDown() {
        reset(paymentGateway);
        mockPaymentGateway.reset();
    }

    @Test
    @DisplayName("1. Confirms zero DB transactions or Hikari connections are held during 250ms gateway initiate/refund/query I/O")
    void shouldExecuteAllPaymentGatewayCallsOutsideDbTransactionsAndReleaseConnections() {
        // Simulate 250ms external payment gateway network latency
        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 250, false, null);

        AtomicBoolean txActiveDuringInitiate = new AtomicBoolean(true);
        AtomicInteger activeHikariDuringInitiate = new AtomicInteger(99);
        AtomicBoolean txActiveDuringRefund = new AtomicBoolean(true);
        AtomicBoolean txActiveDuringQuery = new AtomicBoolean(true);

        doAnswer(invocation -> {
            txActiveDuringInitiate.set(TransactionSynchronizationManager.isActualTransactionActive());
            double active = meterRegistry.get("hikaricp.connections.active").gauge().value();
            activeHikariDuringInitiate.set((int) active);
            return invocation.callRealMethod();
        }).when(paymentGateway).initiatePayment(any(PaymentGatewayRequest.class));

        doAnswer(invocation -> {
            txActiveDuringRefund.set(TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(paymentGateway).refundPayment(any(PaymentRefundRequest.class));

        doAnswer(invocation -> {
            txActiveDuringQuery.set(TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(paymentGateway).queryPaymentStatus(anyString(), anyString());

        // 1. Initiate payment with 250ms gateway delay -> must have 0 active transactions & 0 active Hikari connections during I/O
        ReservationResponse res1 = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeat1.getId()), UUID.randomUUID().toString()),
                customerAuth);
        var booking1 = bookingService.createBooking(
                new CreateBookingRequest(res1.id(), UUID.randomUUID().toString()), customerAuth);

        Timer hikariUsageTimer = meterRegistry.find("hikaricp.connections.usage").timer();
        assertThat(hikariUsageTimer).isNotNull();
        double usageTotalBeforeMs = hikariUsageTimer.totalTime(TimeUnit.MILLISECONDS);
        long usageCountBefore = hikariUsageTimer.count();

        long initiateStartNs = System.nanoTime();
        paymentService.initiatePayment(
                new InitiatePaymentRequest(booking1.id(), PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"),
                customerAuth);
        long totalInitiateMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - initiateStartNs);

        double dbHoldTotalDeltaMs = hikariUsageTimer.totalTime(TimeUnit.MILLISECONDS) - usageTotalBeforeMs;
        long usageCountDelta = hikariUsageTimer.count() - usageCountBefore;

        System.out.printf("[TASK32-TX-AUDIT] totalInitiateMs=%d, hikariCheckouts=%d, dbConnectionHoldDeltaMs=%.2f, txActiveDuringGateway=%s, activeHikariDuringGateway=%d%n",
                totalInitiateMs, usageCountDelta, dbHoldTotalDeltaMs, txActiveDuringInitiate.get(), activeHikariDuringInitiate.get());

        assertThat(txActiveDuringInitiate.get()).isFalse();
        assertThat(activeHikariDuringInitiate.get()).isZero();
        assertThat(totalInitiateMs).isGreaterThanOrEqualTo(240L);
        assertThat(dbHoldTotalDeltaMs).isLessThan(200.0);

        // 2. Cancel booking triggering external refund -> refundPayment runs outside any DB transaction
        bookingCancellationService.cancelBooking(booking1.id(), new CancelBookingRequest("Audit refund"), customerAuth);
        assertThat(txActiveDuringRefund.get()).isFalse();

        // 3. Stuck PENDING payment reconciliation -> queryPaymentStatus runs outside any DB transaction
        ReservationResponse res2 = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeat2.getId()), UUID.randomUUID().toString()),
                customerAuth);
        var booking2 = bookingService.createBooking(
                new CreateBookingRequest(res2.id(), UUID.randomUUID().toString()), customerAuth);

        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.LOST_RESPONSE, 0, false, null);
        var stuckPayment = paymentService.initiatePayment(
                new InitiatePaymentRequest(booking2.id(), PaymentMethod.UPI, UUID.randomUUID().toString(), "INR"),
                customerAuth);
        mockPaymentGateway.registerTrueStatus(
                stuckPayment.transactionReference(), PaymentGatewayResult.GatewayOutcome.SUCCESS);

        Instant staleAt = Instant.now().minusSeconds(120);
        jdbcTemplate.update("UPDATE payments SET updated_at = ? WHERE id = ?", Timestamp.from(staleAt), stuckPayment.id());

        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 100, false, null);
        int reconciled = reconciliationService.reconcileStuckBatch();
        assertThat(reconciled).isEqualTo(1);
        assertThat(txActiveDuringQuery.get()).isFalse();
    }
}
