package com.ticketbooking.reservation.service;

import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.InvalidStateException;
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
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ConditionalUpdateSeatReservationStrategy Unit Tests")
class ConditionalUpdateSeatReservationStrategyUnitTest {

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

        Screen screen = Screen.builder().name("Audi 1").totalSeats(100).build();
        ReflectionTestUtils.setField(screen, "id", 50L);

        testShow = Show.builder()
                .screen(screen)
                .status(ShowStatus.SCHEDULED)
                .showTime(Instant.now().plusSeconds(3600))
                .availableSeats(100)
                .build();
        ReflectionTestUtils.setField(testShow, "id", 20L);

        Seat physicalSeat1 = Seat.builder().screen(screen).seatRow("A").seatNumber("1").seatType(SeatType.REGULAR).build();
        ReflectionTestUtils.setField(physicalSeat1, "id", 101L);

        Seat physicalSeat2 = Seat.builder().screen(screen).seatRow("A").seatNumber("2").seatType(SeatType.REGULAR).build();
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
    @DisplayName("Should successfully acquire seats when affected row count equals requested seats count")
    void shouldSuccessfullyAcquireSeatsWhenCountMatches() {
        // Arrange
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1002L, 1001L), "idemp-key-1");
        when(reservationProperties.getHoldDuration()).thenReturn(Duration.ofMinutes(5));
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-key-1")).thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));
        when(showSeatRepository.findByIdInWithSeats(anyCollection())).thenReturn(List.of(seat1, seat2));

        Reservation savedReservation = Reservation.builder()
                .user(testUser)
                .show(testShow)
                .status(ReservationStatus.HELD)
                .totalAmount(BigDecimal.valueOf(300.00))
                .build();
        ReflectionTestUtils.setField(savedReservation, "id", 500L);
        when(reservationRepository.saveAndFlush(any(Reservation.class))).thenReturn(savedReservation);

        // Conditional UPDATE succeeds for both seats (updatedRows = 2)
        when(showSeatRepository.acquireSeatsConditionally(eq(20L), anyCollection(), eq(500L), any(Instant.class), any(Instant.class)))
                .thenReturn(2);

        ReservationResponse mockResponse = new ReservationResponse(
                500L, "token-xyz", "idemp-key-1", 10L, "alice@example.com", 20L,
                "Movie Title", "Theatre Name", "Screen Name", ReservationStatus.HELD,
                BigDecimal.valueOf(300.00), Instant.now().plusSeconds(300), List.of(), Instant.now()
        );
        when(reservationMapper.toResponse(any(Reservation.class))).thenReturn(mockResponse);

        // Act
        ReservationResponse result = strategy.reserveSeats(request, 10L);

        // Assert
        assertThat(result).isNotNull();
        assertThat(result.id()).isEqualTo(500L);

        // Verify sorted seat IDs passed to conditional update
        ArgumentCaptor<Collection<Long>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(showSeatRepository).acquireSeatsConditionally(eq(20L), captor.capture(), eq(500L), any(Instant.class), any(Instant.class));
        List<Long> capturedIds = captor.getValue().stream().toList();
        assertThat(capturedIds).containsExactly(1001L, 1002L); // sorted order
    }

    @Test
    @DisplayName("Should throw SeatUnavailableException when affected row count is less than requested count")
    void shouldThrowSeatUnavailableExceptionWhenRowCountMismatch() {
        // Arrange
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1001L, 1002L), "idemp-key-2");
        when(reservationProperties.getHoldDuration()).thenReturn(Duration.ofMinutes(5));
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-key-2")).thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));
        when(showSeatRepository.findByIdInWithSeats(anyCollection())).thenReturn(List.of(seat1, seat2));

        Reservation savedReservation = Reservation.builder()
                .user(testUser)
                .show(testShow)
                .status(ReservationStatus.HELD)
                .build();
        ReflectionTestUtils.setField(savedReservation, "id", 501L);
        when(reservationRepository.saveAndFlush(any(Reservation.class))).thenReturn(savedReservation);

        // Only 1 row was updated because seat 1002 was already held by another customer
        when(showSeatRepository.acquireSeatsConditionally(eq(20L), anyCollection(), eq(501L), any(Instant.class), any(Instant.class)))
                .thenReturn(1);

        // Act & Assert
        assertThatThrownBy(() -> strategy.reserveSeats(request, 10L))
                .isInstanceOf(SeatUnavailableException.class)
                .hasMessageContaining("unavailable for show 20");
    }

    @Test
    @DisplayName("Should return existing reservation on idempotent replay by the same user")
    void shouldReplayExistingReservationForSameUser() {
        // Arrange
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1001L), "idemp-key-replay");

        Reservation existingReservation = Reservation.builder()
                .user(testUser)
                .show(testShow)
                .status(ReservationStatus.HELD)
                .build();
        ReflectionTestUtils.setField(existingReservation, "id", 999L);
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-key-replay"))
                .thenReturn(Optional.of(existingReservation));

        ReservationResponse mockResponse = new ReservationResponse(
                999L, "token-existing", "idemp-key-replay", 10L, "alice@example.com", 20L,
                "Movie Title", "Theatre Name", "Screen Name", ReservationStatus.HELD,
                BigDecimal.valueOf(150.00), Instant.now().plusSeconds(300), List.of(), Instant.now()
        );
        when(reservationMapper.toResponse(existingReservation)).thenReturn(mockResponse);

        // Act
        ReservationResponse result = strategy.reserveSeats(request, 10L);

        // Assert
        assertThat(result.id()).isEqualTo(999L);
        verify(showSeatRepository, never()).acquireSeatsConditionally(anyLong(), anyCollection(), anyLong(), any(), any());
    }

    @Test
    @DisplayName("Should allow same idempotency key for different users (scoped per user)")
    void shouldAllowSameIdempotencyKeyForDifferentUsers() {
        // Arrange
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1001L), "shared-idemp-key");

        when(reservationProperties.getHoldDuration()).thenReturn(Duration.ofMinutes(5));
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "shared-idemp-key"))
                .thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));
        when(showSeatRepository.findByIdInWithSeats(anyCollection())).thenReturn(List.of(seat1));

        Reservation savedReservation = Reservation.builder()
                .user(testUser)
                .show(testShow)
                .status(ReservationStatus.HELD)
                .build();
        ReflectionTestUtils.setField(savedReservation, "id", 666L);
        when(reservationRepository.saveAndFlush(any(Reservation.class))).thenReturn(savedReservation);
        when(showSeatRepository.acquireSeatsConditionally(eq(20L), anyCollection(), eq(666L), any(Instant.class), any(Instant.class)))
                .thenReturn(1);

        ReservationResponse mockResponse = new ReservationResponse(
                666L, "token-diff-user", "shared-idemp-key", 10L, "alice@example.com", 20L,
                "Movie", "Theatre", "Screen", ReservationStatus.HELD,
                BigDecimal.valueOf(150.00), Instant.now().plusSeconds(300), List.of(), Instant.now()
        );
        when(reservationMapper.toResponse(any(Reservation.class))).thenReturn(mockResponse);

        // Act
        ReservationResponse result = strategy.reserveSeats(request, 10L);

        // Assert
        assertThat(result.id()).isEqualTo(666L);
    }

    @Test
    @DisplayName("Should reject reservation request if show is not scheduled")
    void shouldRejectReservationWhenShowNotScheduled() {
        // Arrange
        testShow.setStatus(ShowStatus.CANCELLED);
        when(reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(10L, "idemp-show-cancel")).thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(20L)).thenReturn(Optional.of(testShow));

        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1001L), "idemp-show-cancel");

        // Act & Assert
        assertThatThrownBy(() -> strategy.reserveSeats(request, 10L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Cannot reserve seats for cancelled show ID: 20");
    }
}
