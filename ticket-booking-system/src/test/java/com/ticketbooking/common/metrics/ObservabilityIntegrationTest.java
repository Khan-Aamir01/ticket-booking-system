package com.ticketbooking.common.metrics;

import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.config.CorrelationIdFilter;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.gateway.MockPaymentGateway;
import com.ticketbooking.payment.service.PaymentService;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.service.ExpiryService;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Tag("integration")
@AutoConfigureMockMvc
@DisplayName("Task 27: Correlation ID, Custom Micrometer Metrics, Actuator & Hikari Pool Metrics Tests")
class ObservabilityIntegrationTest extends AbstractIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private MeterRegistry meterRegistry;
    @Autowired private JwtService jwtService;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Autowired private UserRepository userRepository;
    @Autowired private TheatreRepository theatreRepository;
    @Autowired private ScreenRepository screenRepository;
    @Autowired private SeatRepository seatRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private ShowRepository showRepository;
    @Autowired private ShowSeatRepository showSeatRepository;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private ReservationService reservationService;
    @Autowired private ExpiryService expiryService;
    @Autowired private BookingService bookingService;
    @Autowired private PaymentService paymentService;
    @Autowired private MockPaymentGateway mockPaymentGateway;

    private User admin;
    private User customer;
    private String adminJwt;
    private UsernamePasswordAuthenticationToken customerAuth;
    private Show show;
    private ShowSeat showSeat1;
    private ShowSeat showSeat2;

    @BeforeEach
    void setUp() {
        mockPaymentGateway.reset();

        admin = userRepository.save(User.builder()
                .email("obs_admin_" + UUID.randomUUID() + "@cinema.com")
                .fullName("Obs Admin")
                .passwordHash("hashed")
                .role(UserRole.ADMIN)
                .enabled(true)
                .build());
        adminJwt = jwtService.generateToken(admin);

        customer = userRepository.save(User.builder()
                .email("obs_cust_" + UUID.randomUUID() + "@mail.com")
                .fullName("Obs Customer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .enabled(true)
                .build());
        customerAuth = new UsernamePasswordAuthenticationToken(customer.getEmail(), null, List.of());

        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("IMAX Obs " + UUID.randomUUID()).city("Bengaluru").address("MG Road").build());
        Screen screen = screenRepository.save(Screen.builder()
                .name("Screen 1").theatre(theatre).totalSeats(10).build());
        Seat s1 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build());
        Seat s2 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A2").seatType(SeatType.REGULAR).build());
        Movie movie = movieRepository.save(Movie.builder()
                .title("Arrival").description("Sci-Fi").durationMinutes(116)
                .language("English").releaseDate(LocalDate.of(2016, 11, 11)).genre("Sci-Fi").build());

        show = showRepository.save(Show.builder()
                .movie(movie).screen(screen)
                .showTime(Instant.now().plus(3, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(5, ChronoUnit.HOURS))
                .basePrice(new BigDecimal("300.00"))
                .availableSeats(2)
                .status(ShowStatus.SCHEDULED)
                .build());

        showSeat1 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(s1).price(new BigDecimal("300.00")).status(ShowSeatStatus.AVAILABLE).build());
        showSeat2 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(s2).price(new BigDecimal("300.00")).status(ShowSeatStatus.AVAILABLE).build());
    }

    @AfterEach
    void tearDown() {
        mockPaymentGateway.reset();
    }

    @Test
    @DisplayName("1. Echoes or generates X-Correlation-Id header on every HTTP response")
    void shouldPropagateAndGenerateCorrelationIdHeader() throws Exception {
        mockMvc.perform(get("/actuator/health")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "loadtest-req-001"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "loadtest-req-001"));

        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(CorrelationIdFilter.CORRELATION_ID_HEADER));
    }

    @Test
    @DisplayName("2. Exposes custom business metrics and Hikari pool metrics via Actuator after real reservation, conflict, expiry, failure, and confirmation")
    void shouldExposeCustomAndHikariMetricsViaActuator() throws Exception {
        double attemptsBefore = meterRegistry.counter(BookingMetricsService.METRIC_RESERVATION_ATTEMPTS).count();
        double conflictsBefore = meterRegistry.counter(BookingMetricsService.METRIC_RESERVATION_CONFLICTS).count();
        double expiredBefore = meterRegistry.counter(BookingMetricsService.METRIC_RESERVATIONS_EXPIRED).count();
        double confirmedBefore = meterRegistry.counter(BookingMetricsService.METRIC_BOOKINGS_CONFIRMED).count();
        double failuresBefore = meterRegistry.counter(BookingMetricsService.METRIC_PAYMENT_FAILURES).count();

        // 1. Successful reservation -> reservation_attempts +1
        ReservationResponse res1 = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeat1.getId()), UUID.randomUUID().toString()),
                customerAuth);

        // 2. Conflicting reservation on held seat1 -> reservation_attempts +1, reservation_conflicts +1
        assertThatThrownBy(() -> reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeat1.getId()), UUID.randomUUID().toString()),
                customerAuth))
                .isInstanceOf(SeatUnavailableException.class);

        // 3. Create booking, fail payment once (payment_failures +1), retry & succeed (bookings_confirmed +1)
        var bookingResp = bookingService.createBooking(
                new CreateBookingRequest(res1.id(), UUID.randomUUID().toString()), customerAuth);

        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.FAILURE, 0, false, "Card declined");
        paymentService.initiatePayment(
                new InitiatePaymentRequest(bookingResp.id(), PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"),
                customerAuth);

        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 0, false, null);
        paymentService.initiatePayment(
                new InitiatePaymentRequest(bookingResp.id(), PaymentMethod.UPI, UUID.randomUUID().toString(), "INR"),
                customerAuth);

        // 4. Create second reservation, backdate expires_at in DB, run ExpiryService -> reservations_expired +1 & timer recorded
        ReservationResponse res2 = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeat2.getId()), UUID.randomUUID().toString()),
                customerAuth);

        Instant past = Instant.now().minusSeconds(120);
        jdbcTemplate.update("UPDATE reservations SET expires_at = ? WHERE id = ?", Timestamp.from(past), res2.id());
        jdbcTemplate.update("UPDATE show_seats SET hold_expires_at = ? WHERE reservation_id = ?", Timestamp.from(past), res2.id());

        int expiredCount = expiryService.processExpiredBatch();
        assertThat(expiredCount).isEqualTo(1);
        Reservation reloadedRes2 = reservationRepository.findById(res2.id()).orElseThrow();
        assertThat(reloadedRes2.getStatus().name()).isEqualTo("EXPIRED");

        // Verify counter deltas directly on MeterRegistry
        assertThat(meterRegistry.counter(BookingMetricsService.METRIC_RESERVATION_ATTEMPTS).count() - attemptsBefore)
                .isEqualTo(3.0);
        assertThat(meterRegistry.counter(BookingMetricsService.METRIC_RESERVATION_CONFLICTS).count() - conflictsBefore)
                .isEqualTo(1.0);
        assertThat(meterRegistry.counter(BookingMetricsService.METRIC_RESERVATIONS_EXPIRED).count() - expiredBefore)
                .isEqualTo(1.0);
        assertThat(meterRegistry.counter(BookingMetricsService.METRIC_BOOKINGS_CONFIRMED).count() - confirmedBefore)
                .isEqualTo(1.0);
        assertThat(meterRegistry.counter(BookingMetricsService.METRIC_PAYMENT_FAILURES).count() - failuresBefore)
                .isEqualTo(1.0);

        // Verify custom metrics & HikariCP pool metrics via HTTP /actuator/metrics/**
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status", is("UP")));

        for (String metricName : List.of(
                BookingMetricsService.METRIC_RESERVATION_ATTEMPTS,
                BookingMetricsService.METRIC_RESERVATION_CONFLICTS,
                BookingMetricsService.METRIC_RESERVATIONS_EXPIRED,
                BookingMetricsService.METRIC_BOOKINGS_CONFIRMED,
                BookingMetricsService.METRIC_PAYMENT_FAILURES,
                BookingMetricsService.METRIC_OUTBOX_PENDING_COUNT,
                BookingMetricsService.METRIC_EXPIRY_BATCH_DURATION,
                "hikaricp.connections",
                "hikaricp.connections.active",
                "hikaricp.connections.idle",
                "hikaricp.connections.pending",
                "hikaricp.connections.acquire",
                "hikaricp.connections.usage"
        )) {
            mockMvc.perform(get("/actuator/metrics/" + metricName)
                            .header("Authorization", "Bearer " + adminJwt))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name", is(metricName)))
                    .andExpect(jsonPath("$.measurements.length()", greaterThanOrEqualTo(1)));
        }
    }
}
