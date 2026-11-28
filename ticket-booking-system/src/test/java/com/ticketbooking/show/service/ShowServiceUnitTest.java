package com.ticketbooking.show.service;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.show.dto.CreateShowRequest;
import com.ticketbooking.show.dto.ShowResponse;
import com.ticketbooking.show.dto.ShowSeatResponse;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.mapper.ShowMapper;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatBatchRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.ScreenType;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.service.TheatreAuthorizationService;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShowServiceUnitTest {

    @Mock
    private ShowRepository showRepository;

    @Mock
    private ShowSeatRepository showSeatRepository;

    @Mock
    private ShowSeatBatchRepository showSeatBatchRepository;

    @Mock
    private MovieRepository movieRepository;

    @Mock
    private ScreenRepository screenRepository;

    @Mock
    private SeatRepository seatRepository;

    @Spy
    private ShowMapper showMapper = new ShowMapper();

    @Spy
    private TheatreAuthorizationService authorizationService = new TheatreAuthorizationService();

    private ShowService showService;

    private Movie testMovie;
    private Theatre testTheatre;
    private Screen testScreen;
    private Authentication adminAuth;

    @BeforeEach
    void setUp() {
        showService = new ShowService(
                showRepository,
                showSeatRepository,
                showSeatBatchRepository,
                movieRepository,
                screenRepository,
                seatRepository,
                showMapper,
                authorizationService
        );

        testMovie = Movie.builder()
                .title("Interstellar")
                .durationMinutes(169)
                .language("English")
                .genre("Sci-Fi")
                .isActive(true)
                .build();
        ReflectionTestUtils.setField(testMovie, "id", 1L);

        testTheatre = Theatre.builder()
                .name("PVR IMAX")
                .city("Bengaluru")
                .address("Koramangala")
                .isActive(true)
                .build();
        ReflectionTestUtils.setField(testTheatre, "id", 10L);

        testScreen = Screen.builder()
                .theatre(testTheatre)
                .name("Audi 1")
                .totalSeats(150)
                .screenType(ScreenType.IMAX)
                .isActive(true)
                .build();
        ReflectionTestUtils.setField(testScreen, "id", 100L);

        adminAuth = new UsernamePasswordAuthenticationToken(
                "admin@system.com",
                "password",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
    }

    @Test
    @DisplayName("Should derive endTime automatically as startTime + movie duration + buffer (default 20 mins)")
    void shouldDeriveEndTimeWithTurnaroundBuffer() {
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES);

        CreateShowRequest request = new CreateShowRequest(
                1L,
                100L,
                startTime,
                null, // Automatically derive endTime
                20,   // 20 mins buffer
                new BigDecimal("250.00"),
                Map.of(SeatType.REGULAR, new BigDecimal("250.00"), SeatType.RECLINER, new BigDecimal("450.00")),
                "Asia/Kolkata"
        );

        when(movieRepository.findByIdAndIsActiveTrue(1L)).thenReturn(Optional.of(testMovie));
        when(screenRepository.findByIdWithLock(100L)).thenReturn(Optional.of(testScreen));
        when(showRepository.hasOverlappingShows(eq(100L), eq(ShowStatus.SCHEDULED), any(), any())).thenReturn(false);

        when(showRepository.save(any(Show.class))).thenAnswer(inv -> {
            Show s = inv.getArgument(0);
            ReflectionTestUtils.setField(s, "id", 501L);
            return s;
        });

        Seat seat1 = Seat.builder().screen(testScreen).seatRow("A").seatNumber("A1").seatType(SeatType.RECLINER).build();
        Seat seat2 = Seat.builder().screen(testScreen).seatRow("B").seatNumber("B1").seatType(SeatType.REGULAR).build();
        when(seatRepository.findByScreenIdOrderBySeatRowAscSeatNumberAsc(100L)).thenReturn(List.of(seat1, seat2));
        when(showSeatBatchRepository.batchInsertShowSeats(eq(501L), anyList(), anyMap(), any())).thenReturn(2);

        ShowResponse response = showService.createShow(request, adminAuth);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(501L);

        // Expected end time = startTime + 169 mins (movie) + 20 mins (buffer) = 189 mins
        Instant expectedEndTime = startTime.plus(Duration.ofMinutes(189));
        assertThat(response.endTime()).isEqualTo(expectedEndTime);
        assertThat(response.availableSeats()).isEqualTo(2);

        // Verify JDBC batch insert invocation
        verify(showSeatBatchRepository).batchInsertShowSeats(
                eq(501L),
                eq(List.of(seat1, seat2)),
                argThat(pricing -> pricing.get(SeatType.RECLINER).compareTo(new BigDecimal("450.00")) == 0
                        && pricing.get(SeatType.REGULAR).compareTo(new BigDecimal("250.00")) == 0),
                eq(new BigDecimal("250.00"))
        );
    }

    @Test
    @DisplayName("Should reject start time in the past")
    void shouldRejectStartTimeInPast() {
        Instant pastStartTime = Instant.now().minus(1, ChronoUnit.HOURS);
        CreateShowRequest request = new CreateShowRequest(
                1L, 100L, pastStartTime, null, 20, new BigDecimal("200.00"), null, null
        );

        assertThatThrownBy(() -> showService.createShow(request, adminAuth))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Show start time cannot be in the past");
    }

    @Test
    @DisplayName("Should reject end time before start time")
    void shouldRejectEndTimeBeforeStartTime() {
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);
        Instant invalidEndTime = startTime.minus(30, ChronoUnit.MINUTES);

        CreateShowRequest request = new CreateShowRequest(
                1L, 100L, startTime, invalidEndTime, null, new BigDecimal("200.00"), null, null
        );

        when(movieRepository.findByIdAndIsActiveTrue(1L)).thenReturn(Optional.of(testMovie));

        assertThatThrownBy(() -> showService.createShow(request, adminAuth))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Show end time must be strictly after start time");
    }

    @Test
    @DisplayName("Should reject show duration shorter than movie duration")
    void shouldRejectDurationShorterThanMovieRuntime() {
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);
        // Movie runtime is 169 mins, requested duration is only 60 mins
        Instant shortEndTime = startTime.plus(Duration.ofMinutes(60));

        CreateShowRequest request = new CreateShowRequest(
                1L, 100L, startTime, shortEndTime, null, new BigDecimal("200.00"), null, null
        );

        when(movieRepository.findByIdAndIsActiveTrue(1L)).thenReturn(Optional.of(testMovie));

        assertThatThrownBy(() -> showService.createShow(request, adminAuth))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Show duration (60 mins) cannot be shorter than movie duration (169 mins)");
    }

    @Test
    @DisplayName("Should reject overlapping show on the same screen (409 Conflict)")
    void shouldRejectOverlappingShow() {
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);

        CreateShowRequest request = new CreateShowRequest(
                1L, 100L, startTime, null, 20, new BigDecimal("200.00"), null, null
        );

        when(movieRepository.findByIdAndIsActiveTrue(1L)).thenReturn(Optional.of(testMovie));
        when(screenRepository.findByIdWithLock(100L)).thenReturn(Optional.of(testScreen));

        // Simulate database finding an overlapping show interval on screen 100
        when(showRepository.hasOverlappingShows(eq(100L), eq(ShowStatus.SCHEDULED), any(), any()))
                .thenReturn(true);

        assertThatThrownBy(() -> showService.createShow(request, adminAuth))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("already has an overlapping show scheduled");

        verify(showRepository, never()).save(any(Show.class));
    }

    @Test
    @DisplayName("Should reject unassigned THEATRE_MANAGER on show creation (403 Forbidden)")
    void shouldRejectUnassignedManager() {
        User assignedManager = User.builder().email("assigned@pvr.com").role(UserRole.THEATRE_MANAGER).build();
        testTheatre.setManager(assignedManager);

        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);
        CreateShowRequest request = new CreateShowRequest(
                1L, 100L, startTime, null, 20, new BigDecimal("200.00"), null, null
        );

        when(movieRepository.findByIdAndIsActiveTrue(1L)).thenReturn(Optional.of(testMovie));
        when(screenRepository.findByIdWithLock(100L)).thenReturn(Optional.of(testScreen));

        Authentication unassignedManagerAuth = new UsernamePasswordAuthenticationToken(
                "other.manager@pvr.com",
                "password",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_THEATRE_MANAGER"))
        );

        assertThatThrownBy(() -> showService.createShow(request, unassignedManagerAuth))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("You are not the assigned manager");
    }

    @Test
    @DisplayName("Should handle date boundary and timezone conversion at API boundary")
    void shouldHandleDateBoundaryAndTimezoneConversion() {
        // Create a UTC time that crosses into the next date in Asia/Kolkata (+05:30)
        // 2026-12-31 20:00:00 UTC is 2027-01-01 01:30:00 in Asia/Kolkata!
        Instant midnightBoundary = Instant.parse("2026-12-31T20:00:00Z");

        Show show = Show.builder()
                .movie(testMovie)
                .screen(testScreen)
                .showTime(midnightBoundary)
                .endTime(midnightBoundary.plus(Duration.ofMinutes(180)))
                .basePrice(new BigDecimal("300.00"))
                .availableSeats(100)
                .status(ShowStatus.SCHEDULED)
                .build();
        ReflectionTestUtils.setField(show, "id", 777L);

        when(showRepository.findByIdWithDetails(777L)).thenReturn(Optional.of(show));
        when(showSeatRepository.findByShowIdWithSeats(777L)).thenReturn(Collections.emptyList());

        // Client requests display in Asia/Kolkata
        ShowResponse response = showService.getShowById(777L, "Asia/Kolkata");

        assertThat(response).isNotNull();
        assertThat(response.startTime()).isEqualTo(midnightBoundary); // Stored in UTC
        assertThat(response.formattedStartTime()).contains("2027-01-01 01:30:00 IST"); // Boundary converted
    }

    @Test
    @DisplayName("getShowSeats: Should treat HELD row whose hold_expires_at has passed as AVAILABLE")
    void shouldTreatHeldSeatWithExpiredHoldAsAvailable() {
        Long showId = 100L;
        when(showRepository.existsById(showId)).thenReturn(true);

        Instant pastExpiredTime = Instant.now().minus(5, ChronoUnit.MINUTES);
        Instant futureHoldTime = Instant.now().plus(10, ChronoUnit.MINUTES);

        Seat seatA1 = Seat.builder().screen(testScreen).seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build();
        ReflectionTestUtils.setField(seatA1, "id", 1L);

        Seat seatA2 = Seat.builder().screen(testScreen).seatRow("A").seatNumber("A2").seatType(SeatType.PREMIUM).build();
        ReflectionTestUtils.setField(seatA2, "id", 2L);

        Seat seatA3 = Seat.builder().screen(testScreen).seatRow("A").seatNumber("A3").seatType(SeatType.RECLINER).build();
        ReflectionTestUtils.setField(seatA3, "id", 3L);

        // Seat 1: HELD with expired hold_expires_at -> Must be resolved as AVAILABLE
        ShowSeat ss1 = ShowSeat.builder()
                .seat(seatA1)
                .price(new BigDecimal("200.00"))
                .status(ShowSeatStatus.HELD)
                .holdExpiresAt(pastExpiredTime)
                .build();
        ReflectionTestUtils.setField(ss1, "id", 101L);

        // Seat 2: HELD with future hold_expires_at -> Must remain HELD
        ShowSeat ss2 = ShowSeat.builder()
                .seat(seatA2)
                .price(new BigDecimal("300.00"))
                .status(ShowSeatStatus.HELD)
                .holdExpiresAt(futureHoldTime)
                .build();
        ReflectionTestUtils.setField(ss2, "id", 102L);

        // Seat 3: BOOKED -> Must remain BOOKED
        ShowSeat ss3 = ShowSeat.builder()
                .seat(seatA3)
                .price(new BigDecimal("450.00"))
                .status(ShowSeatStatus.BOOKED)
                .build();
        ReflectionTestUtils.setField(ss3, "id", 103L);

        when(showSeatRepository.findByShowIdWithSeats(showId)).thenReturn(List.of(ss1, ss2, ss3));

        List<ShowSeatResponse> seats = showService.getShowSeats(showId);

        assertThat(seats).hasSize(3);

        // Verify ss1 is treated as AVAILABLE because hold expired
        ShowSeatResponse r1 = seats.get(0);
        assertThat(r1.seatNumber()).isEqualTo("A1");
        assertThat(r1.category()).isEqualTo(SeatType.REGULAR);
        assertThat(r1.price()).isEqualByComparingTo(new BigDecimal("200.00"));
        assertThat(r1.status()).isEqualTo(ShowSeatStatus.AVAILABLE);

        // Verify ss2 remains HELD because hold is active
        ShowSeatResponse r2 = seats.get(1);
        assertThat(r2.seatNumber()).isEqualTo("A2");
        assertThat(r2.category()).isEqualTo(SeatType.PREMIUM);
        assertThat(r2.status()).isEqualTo(ShowSeatStatus.HELD);

        // Verify ss3 remains BOOKED
        ShowSeatResponse r3 = seats.get(2);
        assertThat(r3.seatNumber()).isEqualTo("A3");
        assertThat(r3.status()).isEqualTo(ShowSeatStatus.BOOKED);
    }

    @Test
    @DisplayName("getShowSeats: Should throw ResourceNotFoundException when show does not exist")
    void shouldThrowNotFoundWhenShowDoesNotExist() {
        when(showRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> showService.getShowSeats(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Show with identifier '999' was not found");
    }
}
