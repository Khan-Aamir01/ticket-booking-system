package com.ticketbooking.reservation.service;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.mapper.ReservationMapper;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.repository.ReservationSeatRepository;
import com.ticketbooking.reservation.service.impl.ConditionalUpdateSeatReservationStrategy;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Task 14: ConditionalUpdateSeatReservationStrategy Workflow Tests")
class Task14ReservationWorkflowUnitTest {

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private ReservationSeatRepository reservationSeatRepository;

    @Mock
    private ShowSeatRepository showSeatRepository;

    @Mock
    private ShowRepository showRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ReservationProperties reservationProperties;

    @Mock
    private ReservationMapper reservationMapper;

    @InjectMocks
    private ConditionalUpdateSeatReservationStrategy strategy;

    private User testUser;
    private Screen testScreen;
    private Show testShow;
    private ShowSeat seat1;
    private ShowSeat seat2;

    @BeforeEach
    void setUp() {
        testUser = User.builder()
                .fullName("Alice Customer")
                .email("alice@example.com")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(testUser, "id", 10L);

        testScreen = Screen.builder()
                .name("Screen 1")
                .totalSeats(100)
                .build();
        ReflectionTestUtils.setField(testScreen, "id", 30L);

        testShow = Show.builder()
                .screen(testScreen)
                .showTime(Instant.now().plusSeconds(3600)) // 1 hour in future
                .endTime(Instant.now().plusSeconds(7200))
                .status(ShowStatus.SCHEDULED)
                .availableSeats(100)
                .build();
        ReflectionTestUtils.setField(testShow, "id", 20L);

        Seat physicalSeat1 = Seat.builder()
                .screen(testScreen)
                .seatRow("A")
                .seatNumber("1")
                .seatType(SeatType.REGULAR)
                .build();
        ReflectionTestUtils.setField(physicalSeat1, "id", 101L);

        Seat physicalSeat2 = Seat.builder()
                .screen(testScreen)
                .seatRow("A")
                .seatNumber("2")
                .seatType(SeatType.REGULAR)
                .build();
        ReflectionTestUtils.setField(physicalSeat2, "id", 102L);

        seat1 = ShowSeat.builder()
                .show(testShow)
                .seat(physicalSeat1)
                .price(BigDecimal.valueOf(150.00))
                .status(ShowSeatStatus.AVAILABLE)
                .build();
        ReflectionTestUtils.setField(seat1, "id", 1001L);

        seat2 = ShowSeat.builder()
                .show(testShow)
                .seat(physicalSeat2)
                .price(BigDecimal.valueOf(150.00))
                .status(ShowSeatStatus.AVAILABLE)
                .build();
        ReflectionTestUtils.setField(seat2, "id", 1002L);
    }

    @Test
    @DisplayName("Should successfully book available seats and return reservation details")
    void shouldSuccessfullyBookAvailableSeats() {
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1001L, 1002L), "idemp-success-1");

        when(reservationProperties.getHoldDuration()).thenReturn(Duration.ofMinutes(5));
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-success-1"))
                .thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));
        when(showSeatRepository.findByIdInWithSeats(anyCollection())).thenReturn(List.of(seat1, seat2));

        Reservation savedReservation = Reservation.builder()
                .user(testUser)
                .show(testShow)
                .status(ReservationStatus.HELD)
                .totalAmount(BigDecimal.valueOf(300.00))
                .build();
        ReflectionTestUtils.setField(savedReservation, "id", 555L);
        when(reservationRepository.saveAndFlush(any(Reservation.class))).thenReturn(savedReservation);

        when(showSeatRepository.acquireSeatsConditionally(eq(20L), anyCollection(), eq(555L), any(Instant.class), any(Instant.class)))
                .thenReturn(2);

        ReservationResponse mockResponse = new ReservationResponse(
                555L, "tok-1", "idemp-success-1", 10L, "alice@example.com", 20L,
                "Movie", "Theatre", "Screen 1", ReservationStatus.HELD,
                BigDecimal.valueOf(300.00), Instant.now().plusSeconds(300), List.of(), Instant.now()
        );
        when(reservationMapper.toResponse(any(Reservation.class))).thenReturn(mockResponse);

        ReservationResponse response = strategy.reserveSeats(request, 10L);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(555L);
        assertThat(response.reservationId()).isEqualTo(555L);
    }

    @Test
    @DisplayName("Should reject booking if show has already started")
    void shouldRejectBookingWhenShowAlreadyStarted() {
        testShow.setShowTime(Instant.now().minusSeconds(120)); // started 2 mins ago
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-started"))
                .thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));

        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1001L), "idemp-started");

        assertThatThrownBy(() -> strategy.reserveSeats(request, 10L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("already started");
    }

    @Test
    @DisplayName("Should reject booking if show is cancelled")
    void shouldRejectBookingWhenShowIsCancelled() {
        testShow.setStatus(ShowStatus.CANCELLED);
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-cancel"))
                .thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));

        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1001L), "idemp-cancel");

        assertThatThrownBy(() -> strategy.reserveSeats(request, 10L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("cancelled show");
    }

    @Test
    @DisplayName("Should reject booking if seats do not belong to the show's screen")
    void shouldRejectBookingWhenSeatsBelongToDifferentScreen() {
        Screen differentScreen = Screen.builder().name("Screen 2").build();
        ReflectionTestUtils.setField(differentScreen, "id", 999L);

        Seat wrongScreenSeat = Seat.builder().screen(differentScreen).seatRow("B").seatNumber("1").build();
        ReflectionTestUtils.setField(wrongScreenSeat, "id", 201L);

        ShowSeat invalidShowSeat = ShowSeat.builder().show(testShow).seat(wrongScreenSeat).price(BigDecimal.valueOf(150.00)).build();
        ReflectionTestUtils.setField(invalidShowSeat, "id", 1003L);

        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-wrong-screen"))
                .thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));
        when(showSeatRepository.findByIdInWithSeats(anyCollection())).thenReturn(List.of(invalidShowSeat));

        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1003L), "idemp-wrong-screen");

        assertThatThrownBy(() -> strategy.reserveSeats(request, 10L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("does not belong to the show's screen ID: 30");
    }

    @Test
    @DisplayName("Should catch DataIntegrityViolationException on concurrent race and return winner reservation")
    void shouldCatchUniqueConstraintViolationAndReturnWinnerReservation() {
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1001L), "idemp-concurrent-race");

        when(reservationProperties.getHoldDuration()).thenReturn(Duration.ofMinutes(5));
        // First check returns empty
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-concurrent-race"))
                .thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));
        when(showSeatRepository.findByIdInWithSeats(anyCollection())).thenReturn(List.of(seat1));

        // saveAndFlush throws unique constraint violation (another concurrent thread won)
        when(reservationRepository.saveAndFlush(any(Reservation.class)))
                .thenThrow(new DataIntegrityViolationException("unique constraint uq_reservations_user_idempotency violated"));

        // Winner reservation is read
        Reservation winnerReservation = Reservation.builder()
                .user(testUser)
                .show(testShow)
                .status(ReservationStatus.HELD)
                .build();
        ReflectionTestUtils.setField(winnerReservation, "id", 777L);

        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-concurrent-race"))
                .thenReturn(Optional.empty()) // initial check
                .thenReturn(Optional.of(winnerReservation)); // winner lookup in catch block

        ReservationResponse mockWinnerResponse = new ReservationResponse(
                777L, "winner-tok", "idemp-concurrent-race", 10L, "alice@example.com", 20L,
                "Movie", "Theatre", "Screen 1", ReservationStatus.HELD,
                BigDecimal.valueOf(150.00), Instant.now().plusSeconds(300), List.of(), Instant.now()
        );
        when(reservationMapper.toResponse(winnerReservation)).thenReturn(mockWinnerResponse);

        ReservationResponse result = strategy.reserveSeats(request, 10L);

        assertThat(result.id()).isEqualTo(777L);
    }
}
