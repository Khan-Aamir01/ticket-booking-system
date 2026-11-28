package com.ticketbooking.reservation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@AutoConfigureMockMvc
@DisplayName("Task 16: Reservation Integration Tests (MockMvc + Testcontainers Oracle)")
class ReservationIntegrationTest extends AbstractIntegrationTest {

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

    private User customer;
    private User otherCustomer;
    private String customerJwt;
    private String otherCustomerJwt;

    private Show show;
    private ShowSeat showSeatA10;
    private ShowSeat showSeatA11;
    private ShowSeat showSeatA12;

    @BeforeEach
    void setupTestData() {
        // 1. Users
        customer = userRepository.save(User.builder()
                .email("cust_" + UUID.randomUUID() + "@mail.com")
                .fullName("Customer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customerJwt = jwtService.generateToken(customer);

        otherCustomer = userRepository.save(User.builder()
                .email("other_" + UUID.randomUUID() + "@mail.com")
                .fullName("Other Customer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        otherCustomerJwt = jwtService.generateToken(otherCustomer);

        // 2. Theatre & Screen
        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("PVR ICON")
                .city("Mumbai")
                .address("Versova")
                .build());

        Screen screen = screenRepository.save(Screen.builder()
                .name("Screen 1")
                .theatre(theatre)
                .totalSeats(100)
                .build());

        // 3. Physical Seats
        Seat seatA10 = seatRepository.save(Seat.builder()
                .screen(screen)
                .seatRow("A")
                .seatNumber("10")
                .seatType(SeatType.REGULAR)
                .build());

        Seat seatA11 = seatRepository.save(Seat.builder()
                .screen(screen)
                .seatRow("A")
                .seatNumber("11")
                .seatType(SeatType.REGULAR)
                .build());

        Seat seatA12 = seatRepository.save(Seat.builder()
                .screen(screen)
                .seatRow("A")
                .seatNumber("12")
                .seatType(SeatType.PREMIUM)
                .build());

        // 4. Movie & Show
        Movie movie = movieRepository.save(Movie.builder()
                .title("Interstellar")
                .description("Sci-fi masterpiece")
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
                .basePrice(BigDecimal.valueOf(200.00))
                .availableSeats(3)
                .status(ShowStatus.SCHEDULED)
                .build());

        // 5. ShowSeats (initial state: AVAILABLE)
        showSeatA10 = showSeatRepository.save(ShowSeat.builder()
                .show(show)
                .seat(seatA10)
                .price(BigDecimal.valueOf(200.00))
                .status(ShowSeatStatus.AVAILABLE)
                .build());

        showSeatA11 = showSeatRepository.save(ShowSeat.builder()
                .show(show)
                .seat(seatA11)
                .price(BigDecimal.valueOf(200.00))
                .status(ShowSeatStatus.AVAILABLE)
                .build());

        showSeatA12 = showSeatRepository.save(ShowSeat.builder()
                .show(show)
                .seat(seatA12)
                .price(BigDecimal.valueOf(250.00))
                .status(ShowSeatStatus.AVAILABLE)
                .build());
    }

    @Test
    @DisplayName("1. Authenticated POST /api/reservations creates reservation, locks seats HELD, sets TTL and creates no extra rows")
    void shouldSuccessfullyCreateReservationAndHoldSeats() throws Exception {
        String key = UUID.randomUUID().toString();
        CreateReservationRequest request = new CreateReservationRequest(
                show.getId(), List.of(showSeatA10.getId(), showSeatA12.getId()), key
        );

        MvcResult result = mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + customerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.status", is("HELD")))
                .andExpect(jsonPath("$.data.totalAmount").value(450.0))
                .andReturn();

        // Verify Database State directly
        List<Reservation> reservations = reservationRepository.findByUserId(customer.getId());
        assertThat(reservations).hasSize(1);
        Reservation reservation = reservations.get(0);
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.HELD);
        assertThat(reservation.getExpiresAt()).isAfter(Instant.now().plus(4, ChronoUnit.MINUTES));

        // Verify ShowSeats updated to HELD with matching reservation_id
        ShowSeat updatedA10 = showSeatRepository.findById(showSeatA10.getId()).orElseThrow();
        ShowSeat updatedA12 = showSeatRepository.findById(showSeatA12.getId()).orElseThrow();
        ShowSeat updatedA11 = showSeatRepository.findById(showSeatA11.getId()).orElseThrow();

        assertThat(updatedA10.getStatus()).isEqualTo(ShowSeatStatus.HELD);
        assertThat(updatedA10.getReservationId()).isEqualTo(reservation.getId());
        assertThat(updatedA10.getHoldExpiresAt()).isEqualTo(reservation.getExpiresAt());

        assertThat(updatedA12.getStatus()).isEqualTo(ShowSeatStatus.HELD);
        assertThat(updatedA12.getReservationId()).isEqualTo(reservation.getId());

        // A11 was not requested -> stays AVAILABLE with NO reservation_id
        assertThat(updatedA11.getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
        assertThat(updatedA11.getReservationId()).isNull();

        // Verify total reservations count in DB equals exactly 1 (no extra rows created)
        assertThat(reservationRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("2. Rollback Test: A10 available, A11 booked; requesting both fails (409) and A10 STAYS AVAILABLE")
    void shouldRollbackCompletelyWhenOneSeatIsBooked() throws Exception {
        long initialReservationCount = reservationRepository.count();

        // Mark A11 as already BOOKED
        showSeatA11.book();
        showSeatA11 = showSeatRepository.saveAndFlush(showSeatA11);

        String key = UUID.randomUUID().toString();
        CreateReservationRequest request = new CreateReservationRequest(
                show.getId(), List.of(showSeatA10.getId(), showSeatA11.getId()), key
        );

        mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + customerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("SEAT_UNAVAILABLE")));

        // Crucial Rollback Verification:
        // A10 must REMAIN AVAILABLE. No partial holds or orphan reservation records.
        ShowSeat refreshedA10 = showSeatRepository.findById(showSeatA10.getId()).orElseThrow();
        assertThat(refreshedA10.getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
        assertThat(refreshedA10.getReservationId()).isNull();

        ShowSeat refreshedA11 = showSeatRepository.findById(showSeatA11.getId()).orElseThrow();
        assertThat(refreshedA11.getStatus()).isEqualTo(ShowSeatStatus.BOOKED);

        // Entire Reservation transaction rolled back -> no new reservations in DB
        assertThat(reservationRepository.count()).isEqualTo(initialReservationCount);
    }

    @Test
    @DisplayName("3. Held Seat Rejected: Attempting to reserve an actively held seat returns 409 Conflict")
    void shouldRejectReservationWhenSeatIsCurrentlyHeld() throws Exception {
        // Create a real placeholder reservation to satisfy foreign key fk_show_seats_reservation
        Reservation dummyHoldingRes = reservationRepository.save(Reservation.builder()
                .reservationToken(UUID.randomUUID().toString())
                .idempotencyKey(UUID.randomUUID().toString())
                .user(otherCustomer)
                .show(show)
                .status(ReservationStatus.HELD)
                .totalAmount(BigDecimal.valueOf(200.00))
                .expiresAt(Instant.now().plus(5, ChronoUnit.MINUTES))
                .build());

        // Mark A10 as actively HELD by dummyHoldingRes
        showSeatA10.hold(dummyHoldingRes.getId(), dummyHoldingRes.getExpiresAt());
        showSeatA10 = showSeatRepository.saveAndFlush(showSeatA10);

        long reservationsBefore = reservationRepository.count();

        CreateReservationRequest request = new CreateReservationRequest(
                show.getId(), List.of(showSeatA10.getId()), UUID.randomUUID().toString()
        );

        mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + customerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("SEAT_UNAVAILABLE")));

        assertThat(reservationRepository.count()).isEqualTo(reservationsBefore);
    }

    @Test
    @DisplayName("4. Booked Seat Rejected: Attempting to reserve an already booked seat returns 409 Conflict")
    void shouldRejectReservationWhenSeatIsBooked() throws Exception {
        showSeatA10.book();
        showSeatA10 = showSeatRepository.saveAndFlush(showSeatA10);

        CreateReservationRequest request = new CreateReservationRequest(
                show.getId(), List.of(showSeatA10.getId()), UUID.randomUUID().toString()
        );

        mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + customerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("SEAT_UNAVAILABLE")));
    }

    @Test
    @DisplayName("5. Expired Hold Reclaimed: A seat whose hold_expires_at has PASSED can be reserved successfully")
    void shouldSuccessfullyReserveSeatWithExpiredPriorHold() throws Exception {
        // Create an expired reservation to satisfy foreign key
        Reservation expiredRes = reservationRepository.save(Reservation.builder()
                .reservationToken(UUID.randomUUID().toString())
                .idempotencyKey(UUID.randomUUID().toString())
                .user(otherCustomer)
                .show(show)
                .status(ReservationStatus.EXPIRED)
                .totalAmount(BigDecimal.valueOf(200.00))
                .expiresAt(Instant.now().minus(2, ChronoUnit.MINUTES))
                .build());

        // Prior hold on A10 expired 2 minutes ago
        showSeatA10.hold(expiredRes.getId(), expiredRes.getExpiresAt());
        showSeatA10 = showSeatRepository.saveAndFlush(showSeatA10);

        CreateReservationRequest request = new CreateReservationRequest(
                show.getId(), List.of(showSeatA10.getId()), UUID.randomUUID().toString()
        );

        mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + customerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status", is("HELD")));

        // Verify A10 successfully acquired by new reservation
        ShowSeat refreshedA10 = showSeatRepository.findById(showSeatA10.getId()).orElseThrow();
        assertThat(refreshedA10.getStatus()).isEqualTo(ShowSeatStatus.HELD);
        assertThat(refreshedA10.getReservationId()).isNotEqualTo(expiredRes.getId());
        assertThat(refreshedA10.getHoldExpiresAt()).isAfter(Instant.now());
    }

    @Test
    @DisplayName("6. GET /api/reservations/{id} rejects other customer with 403 Forbidden")
    void shouldReturn403WhenOtherCustomerViewsReservation() throws Exception {
        // Create reservation for customer 1
        String key = UUID.randomUUID().toString();
        CreateReservationRequest request = new CreateReservationRequest(
                show.getId(), List.of(showSeatA10.getId()), key
        );

        MvcResult result = mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + customerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();

        Reservation res = reservationRepository.findByUserId(customer.getId()).get(0);

        // otherCustomer attempts to access reservation belonging to customer
        mockMvc.perform(get("/api/reservations/" + res.getId())
                        .header("Authorization", "Bearer " + otherCustomerJwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
    }
}
