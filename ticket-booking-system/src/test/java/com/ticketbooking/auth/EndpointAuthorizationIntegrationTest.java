package com.ticketbooking.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.auth.dto.LoginRequest;
import com.ticketbooking.auth.dto.RefreshTokenRequest;
import com.ticketbooking.auth.dto.RegisterRequest;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.config.LoginRateLimitFilter;
import com.ticketbooking.movie.dto.CreateMovieRequest;
import com.ticketbooking.movie.dto.UpdateMovieRequest;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.gateway.MockPaymentGateway;
import com.ticketbooking.payment.service.PaymentService;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.service.ReservationService;
import com.ticketbooking.seat.dto.BulkSeatLayoutRequest;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.show.dto.CreateShowRequest;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.dto.CreateScreenRequest;
import com.ticketbooking.theatre.dto.CreateTheatreRequest;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.ScreenType;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Tag("integration")
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "security.rate-limit.login.enabled=true",
        "security.rate-limit.login.max-attempts=3",
        "security.rate-limit.login.window-seconds=60",
        "security.cors.allowed-origins=http://localhost:3000"
})
@DisplayName("Task 26: Hardening, Rate Limiting, CORS, Refresh Tokens & Per-Endpoint Authorization Tests")
class EndpointAuthorizationIntegrationTest extends AbstractIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private LoginRateLimitFilter loginRateLimitFilter;
    @Autowired private UserRepository userRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private TheatreRepository theatreRepository;
    @Autowired private ScreenRepository screenRepository;
    @Autowired private SeatRepository seatRepository;
    @Autowired private ShowRepository showRepository;
    @Autowired private ShowSeatRepository showSeatRepository;
    @Autowired private ReservationService reservationService;
    @Autowired private BookingService bookingService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private PaymentService paymentService;
    @Autowired private MockPaymentGateway mockPaymentGateway;

    private User admin;
    private User assignedManager;
    private User unassignedManager;
    private User customer1;
    private User customer2;

    private String adminJwt;
    private String assignedManagerJwt;
    private String unassignedManagerJwt;
    private String customer1Jwt;
    private String customer2Jwt;

    private Movie movie;
    private Theatre theatre;
    private Screen screen;
    private Screen deletableScreen;
    private Show show;
    private ShowSeat seat1;
    private ShowSeat seat2;

    @BeforeEach
    void setUp() {
        loginRateLimitFilter.resetBuckets();
        mockPaymentGateway.reset();

        admin = saveUser("admin_" + UUID.randomUUID() + "@cinema.com", UserRole.ADMIN);
        assignedManager = saveUser("mgr1_" + UUID.randomUUID() + "@cinema.com", UserRole.THEATRE_MANAGER);
        unassignedManager = saveUser("mgr2_" + UUID.randomUUID() + "@cinema.com", UserRole.THEATRE_MANAGER);
        customer1 = saveUser("cust1_" + UUID.randomUUID() + "@mail.com", UserRole.CUSTOMER);
        customer2 = saveUser("cust2_" + UUID.randomUUID() + "@mail.com", UserRole.CUSTOMER);

        adminJwt = jwtService.generateToken(admin);
        assignedManagerJwt = jwtService.generateToken(assignedManager);
        unassignedManagerJwt = jwtService.generateToken(unassignedManager);
        customer1Jwt = jwtService.generateToken(customer1);
        customer2Jwt = jwtService.generateToken(customer2);

        movie = movieRepository.save(Movie.builder()
                .title("Dune Part Two")
                .description("Sci-Fi Epic")
                .durationMinutes(166)
                .language("English")
                .releaseDate(LocalDate.of(2024, 3, 1))
                .genre("Sci-Fi")
                .isActive(true)
                .build());

        theatre = theatreRepository.save(Theatre.builder()
                .name("IMAX Auth Test " + UUID.randomUUID())
                .city("Bengaluru")
                .address("MG Road")
                .manager(assignedManager)
                .isActive(true)
                .build());

        screen = screenRepository.save(Screen.builder()
                .name("Screen 1").theatre(theatre).totalSeats(10).screenType(ScreenType.IMAX).build());
        deletableScreen = screenRepository.save(Screen.builder()
                .name("Screen Temp").theatre(theatre).totalSeats(5).screenType(ScreenType.STANDARD).build());

        Seat physical1 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build());
        Seat physical2 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A2").seatType(SeatType.REGULAR).build());

        show = showRepository.save(Show.builder()
                .movie(movie).screen(screen)
                .showTime(Instant.now().plus(4, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(7, ChronoUnit.HOURS))
                .basePrice(new BigDecimal("300.00"))
                .availableSeats(2)
                .status(ShowStatus.SCHEDULED)
                .build());

        seat1 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(physical1).price(new BigDecimal("300.00")).status(ShowSeatStatus.AVAILABLE).build());
        seat2 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(physical2).price(new BigDecimal("300.00")).status(ShowSeatStatus.AVAILABLE).build());
    }

    @AfterEach
    void tearDown() {
        loginRateLimitFilter.resetBuckets();
        mockPaymentGateway.reset();
    }

    @Test
    @DisplayName("1. Refresh token rotation, logout revocation, short access TTL, and role escalation block")
    void shouldSupportRefreshTokenRotationLogoutAndBlockRoleEscalation() throws Exception {
        // Role escalation via /register must return 403 ACCESS_DENIED
        RegisterRequest escalation = new RegisterRequest(
                "evil_" + UUID.randomUUID() + "@mail.com", "Password123!", "Evil", null, UserRole.ADMIN);
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(escalation)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));

        // Normal customer registration issues short-lived access JWT (900s) + refreshToken
        String email = "fresh_" + UUID.randomUUID() + "@mail.com";
        RegisterRequest reg = new RegisterRequest(email, "Password123!", "Fresh User", "+919876543210", null);
        MvcResult regResult = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reg)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.expiresInSeconds", is(900)))
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andReturn();

        String refresh1 = objectMapper.readTree(regResult.getResponse().getContentAsString())
                .path("data").path("refreshToken").asText();

        // Rotate refresh token
        MvcResult refreshRes = mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refresh1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andReturn();

        String refresh2 = objectMapper.readTree(refreshRes.getResponse().getContentAsString())
                .path("data").path("refreshToken").asText();

        // Replaying old refresh1 after rotation must fail with 401
        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refresh1))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));

        // Replaying refresh1 also revoked refresh2 (token reuse detection) -> 401
        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refresh2))))
                .andExpect(status().isUnauthorized());

        // Fresh login + logout revokes new refresh token cleanly
        MvcResult loginRes = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();
        String refresh3 = objectMapper.readTree(loginRes.getResponse().getContentAsString())
                .path("data").path("refreshToken").asText();

        mockMvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refresh3))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refresh3))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("2. Login rate limiting blocks 4th attempt within window with 429 + Retry-After")
    void shouldEnforceLoginRateLimit() throws Exception {
        String badBody = objectMapper.writeValueAsString(new LoginRequest(customer1.getEmail(), "WrongPassword!"));

        for (int i = 1; i <= 3; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(badBody))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code", is("INVALID_CREDENTIALS")));
        }

        // 4th attempt exceeds max-attempts=3 -> 429 TOO_MANY_REQUESTS
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badBody))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.status", is(429)))
                .andExpect(jsonPath("$.code", is("RATE_LIMIT_EXCEEDED")));
    }

    @Test
    @DisplayName("3. CORS allows whitelisted origin and rejects untrusted origin")
    void shouldEnforceCorsAllowlist() throws Exception {
        mockMvc.perform(options("/api/bookings/my")
                        .header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"));

        mockMvc.perform(options("/api/bookings/my")
                        .header("Origin", "https://evil.example.com")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("4. User & Actuator protected endpoints enforce 401/403/200 consistently")
    void shouldAuthorizeUserAndActuatorEndpoints() throws Exception {
        // GET /api/users/me
        mockMvc.perform(get("/api/users/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));
        mockMvc.perform(get("/api/users/me").header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk());

        // PUT /api/users/me
        String updateBody = "{\"fullName\":\"Valid Name\",\"phone\":\"+919999999999\"}";
        mockMvc.perform(put("/api/users/me").contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/users/me").header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isOk());

        // GET /api/users/admin-only
        mockMvc.perform(get("/api/users/admin-only")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/users/admin-only").header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
        mockMvc.perform(get("/api/users/admin-only").header("Authorization", "Bearer " + assignedManagerJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/users/admin-only").header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk());

        // Actuator: /actuator/health public, /actuator/info or /metrics ADMIN-only
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/metrics").header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/metrics").header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("5. Catalog (Movies, Theatres, Screens, Seats, Shows) protected endpoints enforce 401/403/200-201")
    void shouldAuthorizeMovieTheatreScreenAndShowEndpoints() throws Exception {
        String createMovieJson = objectMapper.writeValueAsString(new CreateMovieRequest(
                "Interstellar", "Space", List.of("Sci-Fi"), "English", 169, LocalDate.of(2014, 11, 7), "PG-13", null));
        String updateMovieJson = objectMapper.writeValueAsString(new UpdateMovieRequest(
                "Dune Part Two IMAX", "Sci-Fi", List.of("Sci-Fi"), "English", 166, LocalDate.of(2024, 3, 1), "PG-13", null, true));

        // POST /api/movies
        mockMvc.perform(post("/api/movies").contentType(MediaType.APPLICATION_JSON).content(createMovieJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/movies").header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createMovieJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/movies").header("Authorization", "Bearer " + assignedManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createMovieJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/movies").header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createMovieJson))
                .andExpect(status().isCreated());

        // PUT & DELETE /api/movies/{movieId}
        mockMvc.perform(put("/api/movies/" + movie.getId()).contentType(MediaType.APPLICATION_JSON).content(updateMovieJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/movies/" + movie.getId()).header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(updateMovieJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/movies/" + movie.getId()).header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(updateMovieJson))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/movies/" + movie.getId())).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/movies/" + movie.getId()).header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isForbidden());

        // POST /api/theatres
        String createTheatreJson = objectMapper.writeValueAsString(new CreateTheatreRequest(
                "PVR Orion", "Rajajinagar", "Bengaluru", "KA", "560010", null, assignedManager.getEmail(), null));
        mockMvc.perform(post("/api/theatres").contentType(MediaType.APPLICATION_JSON).content(createTheatreJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/theatres").header("Authorization", "Bearer " + assignedManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createTheatreJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/theatres").header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createTheatreJson))
                .andExpect(status().isCreated());

        // POST /api/theatres/{id}/screens (ADMIN or assigned THEATRE_MANAGER only)
        String createScreenJson = objectMapper.writeValueAsString(
                new CreateScreenRequest("Audi 2", 40, ScreenType.STANDARD));
        mockMvc.perform(post("/api/theatres/" + theatre.getId() + "/screens")
                        .contentType(MediaType.APPLICATION_JSON).content(createScreenJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/theatres/" + theatre.getId() + "/screens")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createScreenJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/theatres/" + theatre.getId() + "/screens")
                        .header("Authorization", "Bearer " + unassignedManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createScreenJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/theatres/" + theatre.getId() + "/screens")
                        .header("Authorization", "Bearer " + assignedManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createScreenJson))
                .andExpect(status().isCreated());

        // POST /api/screens/{id}/seats
        String seatLayoutJson = objectMapper.writeValueAsString(
                new BulkSeatLayoutRequest(List.of("B"), 2, SeatType.REGULAR, null));
        mockMvc.perform(post("/api/screens/" + deletableScreen.getId() + "/seats")
                        .contentType(MediaType.APPLICATION_JSON).content(seatLayoutJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/screens/" + deletableScreen.getId() + "/seats")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(seatLayoutJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/screens/" + deletableScreen.getId() + "/seats")
                        .header("Authorization", "Bearer " + unassignedManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(seatLayoutJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/screens/" + deletableScreen.getId() + "/seats")
                        .header("Authorization", "Bearer " + assignedManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(seatLayoutJson))
                .andExpect(status().isCreated());

        // POST /api/shows
        String createShowJson = objectMapper.writeValueAsString(new CreateShowRequest(
                movie.getId(), screen.getId(),
                Instant.now().plus(24, ChronoUnit.HOURS), Instant.now().plus(27, ChronoUnit.HOURS),
                20, new BigDecimal("400.00"), Map.of(SeatType.REGULAR, new BigDecimal("400.00")), "UTC"));
        mockMvc.perform(post("/api/shows").contentType(MediaType.APPLICATION_JSON).content(createShowJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/shows").header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createShowJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/shows").header("Authorization", "Bearer " + unassignedManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createShowJson))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/shows").header("Authorization", "Bearer " + assignedManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(createShowJson))
                .andExpect(status().isCreated());

        // DELETE /api/screens/{id}
        mockMvc.perform(delete("/api/screens/" + deletableScreen.getId())).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/screens/" + deletableScreen.getId())
                        .header("Authorization", "Bearer " + unassignedManagerJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/screens/" + deletableScreen.getId())
                        .header("Authorization", "Bearer " + assignedManagerJwt))
                .andExpect(status().isOk());

        // DELETE /api/movies/{movieId} by ADMIN
        Movie disposable = movieRepository.save(Movie.builder()
                .title("Disposable").description("Temp").durationMinutes(100)
                .language("English").releaseDate(LocalDate.of(2024, 1, 1)).genre("Drama").isActive(true).build());
        mockMvc.perform(delete("/api/movies/" + disposable.getId())
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("6. Reservations, Bookings & Payments enforce strict authentication (401) and ownership isolation (403/200)")
    void shouldEnforceOwnershipAcrossAllReservationBookingAndPaymentEndpoints() throws Exception {
        var authCustomer1 = new UsernamePasswordAuthenticationToken(
                customer1.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));

        // POST /api/reservations: 401 unauth -> 201 customer1
        String resReqJson = objectMapper.writeValueAsString(
                new CreateReservationRequest(show.getId(), List.of(seat2.getId()), UUID.randomUUID().toString()));
        mockMvc.perform(post("/api/reservations").contentType(MediaType.APPLICATION_JSON).content(resReqJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(resReqJson))
                .andExpect(status().isCreated());

        ReservationResponse reservation = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(seat1.getId()), UUID.randomUUID().toString()),
                authCustomer1);

        // GET /api/reservations/{id} & GET /api/reservations/token/{token}
        mockMvc.perform(get("/api/reservations/" + reservation.id())).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/reservations/" + reservation.id())
                        .header("Authorization", "Bearer " + customer2Jwt))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
        mockMvc.perform(get("/api/reservations/" + reservation.id())
                        .header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/reservations/token/" + reservation.reservationToken()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/reservations/token/" + reservation.reservationToken())
                        .header("Authorization", "Bearer " + customer2Jwt))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
        mockMvc.perform(get("/api/reservations/token/" + reservation.reservationToken())
                        .header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk());

        // POST /api/bookings: 401 unauth -> 403 customer2 -> 201 customer1
        String bookingJson = objectMapper.writeValueAsString(
                new CreateBookingRequest(reservation.id(), UUID.randomUUID().toString()));
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(bookingJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/bookings").header("Authorization", "Bearer " + customer2Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(bookingJson))
                .andExpect(status().isForbidden());
        var bookingResp = bookingService.createBooking(
                new CreateBookingRequest(reservation.id(), UUID.randomUUID().toString()), authCustomer1);
        Booking booking = bookingRepository.findById(bookingResp.id()).orElseThrow();

        // GET /api/bookings/{id} & GET /api/bookings/my
        mockMvc.perform(get("/api/bookings/" + booking.getId())).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/bookings/" + booking.getId())
                        .header("Authorization", "Bearer " + customer2Jwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/bookings/" + booking.getId())
                        .header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/bookings/" + booking.getId())
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/bookings/my")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/bookings/my").header("Authorization", "Bearer " + customer2Jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements", is(0)));

        // POST /api/payments/initiate, GET /api/payments/{paymentId}, GET /api/payments/booking/{bookingId}
        String payJson = objectMapper.writeValueAsString(new InitiatePaymentRequest(
                booking.getId(), PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"));
        mockMvc.perform(post("/api/payments/initiate").contentType(MediaType.APPLICATION_JSON).content(payJson))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/payments/initiate").header("Authorization", "Bearer " + customer2Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content(payJson))
                .andExpect(status().isForbidden());

        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 0, false, null);
        var paymentResp = paymentService.initiatePayment(
                new InitiatePaymentRequest(booking.getId(), PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"),
                authCustomer1);

        mockMvc.perform(get("/api/payments/" + paymentResp.id())).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/payments/" + paymentResp.id())
                        .header("Authorization", "Bearer " + customer2Jwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/payments/" + paymentResp.id())
                        .header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/payments/booking/" + booking.getId())).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/payments/booking/" + booking.getId())
                        .header("Authorization", "Bearer " + customer2Jwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/payments/booking/" + booking.getId())
                        .header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk());

        // POST /api/bookings/{id}/cancel: 401 unauth -> 403 customer2 -> 200 customer1
        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"No longer going\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header("Authorization", "Bearer " + customer2Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"No longer going\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/cancel")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"No longer going\"}"))
                .andExpect(status().isOk());
    }

    private User saveUser(String email, UserRole role) {
        return userRepository.save(User.builder()
                .email(email)
                .passwordHash(passwordEncoder.encode("Password123!"))
                .fullName("Test " + role.name())
                .role(role)
                .enabled(true)
                .build());
    }
}
