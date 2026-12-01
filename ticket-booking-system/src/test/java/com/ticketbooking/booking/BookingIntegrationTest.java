package com.ticketbooking.booking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.booking.entity.BookingEvent;
import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.booking.repository.BookingEventRepository;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@AutoConfigureMockMvc
@DisplayName("Task 18: Booking Integration Tests (MockMvc + Testcontainers Oracle)")
class BookingIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TheatreRepository theatreRepository;

    @Autowired
    private ScreenRepository screenRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private ShowRepository showRepository;

    @Autowired
    private ShowSeatRepository showSeatRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private BookingEventRepository bookingEventRepository;

    private User customer1;
    private User customer2;
    private User admin;
    private String customer1Jwt;
    private String customer2Jwt;
    private String adminJwt;

    private Show show;
    private ShowSeat showSeatA1;
    private ShowSeat showSeatA2;
    private ReservationResponse heldReservation;

    @BeforeEach
    void setupTestData() {
        // 1. Users & JWTs
        customer1 = userRepository.save(User.builder()
                .email("cust1_" + UUID.randomUUID() + "@mail.com")
                .fullName("Alice Customer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customer1Jwt = jwtService.generateToken(customer1);

        customer2 = userRepository.save(User.builder()
                .email("cust2_" + UUID.randomUUID() + "@mail.com")
                .fullName("Bob Customer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customer2Jwt = jwtService.generateToken(customer2);

        admin = userRepository.save(User.builder()
                .email("admin_" + UUID.randomUUID() + "@cinema.com")
                .fullName("Admin")
                .passwordHash("hashed")
                .role(UserRole.ADMIN)
                .build());
        adminJwt = jwtService.generateToken(admin);

        // 2. Cinema Topology
        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("PVR Marketcity " + UUID.randomUUID())
                .city("Bengaluru")
                .address("Whitefield")
                .build());

        Screen screen = screenRepository.save(Screen.builder()
                .name("Screen 1")
                .theatre(theatre)
                .totalSeats(10)
                .build());

        Seat seat1 = seatRepository.save(Seat.builder()
                .screen(screen)
                .seatRow("A")
                .seatNumber("1")
                .seatType(SeatType.REGULAR)
                .build());

        Seat seat2 = seatRepository.save(Seat.builder()
                .screen(screen)
                .seatRow("A")
                .seatNumber("2")
                .seatType(SeatType.REGULAR)
                .build());

        Movie movie = movieRepository.save(Movie.builder()
                .title("Interstellar")
                .description("Sci-Fi")
                .durationMinutes(169)
                .language("English")
                .releaseDate(LocalDate.of(2014, 11, 7))
                .genre("Sci-Fi")
                .build());

        show = showRepository.save(Show.builder()
                .movie(movie)
                .screen(screen)
                .showTime(Instant.now().plus(2, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(5, ChronoUnit.HOURS))
                .basePrice(BigDecimal.valueOf(250.00))
                .availableSeats(2)
                .status(ShowStatus.SCHEDULED)
                .build());

        showSeatA1 = showSeatRepository.save(ShowSeat.builder()
                .show(show)
                .seat(seat1)
                .price(BigDecimal.valueOf(250.00))
                .status(ShowSeatStatus.AVAILABLE)
                .build());

        showSeatA2 = showSeatRepository.save(ShowSeat.builder()
                .show(show)
                .seat(seat2)
                .price(BigDecimal.valueOf(250.00))
                .status(ShowSeatStatus.AVAILABLE)
                .build());

        // 3. Customer 1 places a valid checkout hold (HELD) on seats A1 & A2
        heldReservation = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatA1.getId(), showSeatA2.getId()), UUID.randomUUID().toString()),
                new UsernamePasswordAuthenticationToken(customer1.getEmail(), null, List.of())
        );
    }

    @Test
    @DisplayName("1. POST /api/bookings creates booking in PENDING_PAYMENT, computes BigDecimal total, and records BOOKING_CREATED event")
    void shouldCreateBookingFromHeldReservationAndRecordEvent() throws Exception {
        String idempotencyKey = UUID.randomUUID().toString();
        CreateBookingRequest request = new CreateBookingRequest(heldReservation.id(), idempotencyKey);

        MvcResult result = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.status", is("PENDING_PAYMENT")))
                .andExpect(jsonPath("$.data.totalAmount").value(500.0))
                .andExpect(jsonPath("$.data.seats.length()", is(2)))
                .andExpect(jsonPath("$.data.reservationId", is(heldReservation.id().intValue())))
                .andReturn();

        // Verify Database State directly
        Booking booking = bookingRepository.findByReservationId(heldReservation.id()).orElseThrow();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(booking.getTotalAmount()).isEqualByComparingTo(BigDecimal.valueOf(500.00));
        assertThat(booking.getBookingReference()).startsWith("BKG-");

        // Verify Booking Event audit log in Oracle table booking_events
        List<BookingEvent> events = bookingEventRepository.findByBookingIdOrderByCreatedAtAsc(booking.getId());
        assertThat(events).hasSize(1);
        BookingEvent event = events.get(0);
        assertThat(event.getEventType()).isEqualTo("BOOKING_CREATED");
        assertThat(event.getCreatedBy()).isEqualTo(customer1.getEmail());
        assertThat(event.getPayload()).contains("PENDING_PAYMENT");
        assertThat(event.getPayload()).contains(booking.getBookingReference());
    }

    @Test
    @DisplayName("2. Idempotency Replay: Submitting identical idempotency key returns original booking without duplicates")
    void shouldReturnOriginalBookingOnRepeatedIdempotencyKey() throws Exception {
        String key = UUID.randomUUID().toString();
        CreateBookingRequest request = new CreateBookingRequest(heldReservation.id(), key);

        // First call -> creates booking
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        long bookingsCountBefore = bookingRepository.count();
        long eventsCountBefore = bookingEventRepository.count();

        // Second call with same key -> returns original booking (idempotent replay)
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.idempotencyKey", is(key)));

        // No new rows created in bookings or booking_events
        assertThat(bookingRepository.count()).isEqualTo(bookingsCountBefore);
        assertThat(bookingEventRepository.count()).isEqualTo(eventsCountBefore);
    }

    @Test
    @DisplayName("3. Security / Customer Isolation: Rejects customer attempting to book another customer's reservation (403 Forbidden)")
    void shouldRejectBookingWhenReservationBelongsToAnotherCustomer() throws Exception {
        CreateBookingRequest request = new CreateBookingRequest(heldReservation.id(), UUID.randomUUID().toString());

        // Customer 2 attempts to create booking using Customer 1's reservation
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer2Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden());

        assertThat(bookingRepository.findByReservationId(heldReservation.id())).isEmpty();
    }

    @Test
    @DisplayName("4. Validation: Rejects booking creation when reservation is not HELD or has expired (409 Conflict)")
    void shouldRejectBookingWhenReservationIsNotHeld() throws Exception {
        // Mark reservation as EXPIRED
        Reservation res = reservationRepository.findById(heldReservation.id()).orElseThrow();
        res.setStatus(ReservationStatus.EXPIRED);
        reservationRepository.saveAndFlush(res);

        CreateBookingRequest request = new CreateBookingRequest(heldReservation.id(), UUID.randomUUID().toString());

        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("INVALID_STATE")));
    }

    @Test
    @DisplayName("5. GET /api/bookings/{id} returns booking details for owner (200 OK)")
    void shouldRetrieveBookingByIdForOwner() throws Exception {
        String key = UUID.randomUUID().toString();
        CreateBookingRequest request = new CreateBookingRequest(heldReservation.id(), key);

        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        Booking booking = bookingRepository.findByReservationId(heldReservation.id()).orElseThrow();

        mockMvc.perform(get("/api/bookings/" + booking.getId())
                        .header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id", is(booking.getId().intValue())))
                .andExpect(jsonPath("$.data.bookingReference", is(booking.getBookingReference())))
                .andExpect(jsonPath("$.data.movieTitle", is("Interstellar")));
    }

    @Test
    @DisplayName("6. Security: Rejects other customer from viewing booking by ID (403 Forbidden)")
    void shouldRejectOtherCustomerFromRetrievingBookingById() throws Exception {
        CreateBookingRequest request = new CreateBookingRequest(heldReservation.id(), UUID.randomUUID().toString());
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        Booking booking = bookingRepository.findByReservationId(heldReservation.id()).orElseThrow();

        // Customer 2 attempts to read Customer 1's booking
        mockMvc.perform(get("/api/bookings/" + booking.getId())
                        .header("Authorization", "Bearer " + customer2Jwt))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("7. Admin Access: Allows admin to view any customer's booking (200 OK)")
    void shouldAllowAdminToRetrieveAnyBookingById() throws Exception {
        CreateBookingRequest request = new CreateBookingRequest(heldReservation.id(), UUID.randomUUID().toString());
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        Booking booking = bookingRepository.findByReservationId(heldReservation.id()).orElseThrow();

        mockMvc.perform(get("/api/bookings/" + booking.getId())
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id", is(booking.getId().intValue())));
    }

    @Test
    @DisplayName("8. GET /api/bookings/my returns paginated list of bookings for authenticated customer")
    void shouldRetrievePaginatedBookingsForMyBookings() throws Exception {
        CreateBookingRequest request = new CreateBookingRequest(heldReservation.id(), UUID.randomUUID().toString());
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customer1Jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/bookings/my?page=0&size=10")
                        .header("Authorization", "Bearer " + customer1Jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()", is(1)))
                .andExpect(jsonPath("$.data.totalElements", is(1)))
                .andExpect(jsonPath("$.data.content[0].status", is("PENDING_PAYMENT")));
    }
}
