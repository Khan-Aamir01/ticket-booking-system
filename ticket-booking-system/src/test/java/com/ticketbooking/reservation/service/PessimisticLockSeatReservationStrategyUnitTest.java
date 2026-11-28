package com.ticketbooking.reservation.service;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.mapper.ReservationMapper;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.repository.ReservationSeatRepository;
import com.ticketbooking.reservation.service.impl.PessimisticLockSeatReservationStrategy;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PessimisticLockSeatReservationStrategyUnitTest {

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

    @Spy
    private ReservationMapper reservationMapper = new ReservationMapper();

    private ReservationProperties reservationProperties;
    private PessimisticLockSeatReservationStrategy pessimisticStrategy;

    private User testUser;
    private Show testShow;
    private ShowSeat seat1;
    private ShowSeat seat2;

    @BeforeEach
    void setUp() {
        reservationProperties = new ReservationProperties();
        reservationProperties.setHoldDuration(Duration.ofMinutes(5));

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionTemplate transactionTemplate = new TransactionTemplate(txManager) {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };

        pessimisticStrategy = new PessimisticLockSeatReservationStrategy(
                reservationRepository,
                reservationSeatRepository,
                showSeatRepository,
                showRepository,
                userRepository,
                reservationProperties,
                reservationMapper,
                transactionTemplate
        );

        testUser = User.builder().email("user@mail.com").role(UserRole.CUSTOMER).build();
        ReflectionTestUtils.setField(testUser, "id", 10L);

        Theatre theatre = Theatre.builder().name("INOX").city("Mumbai").build();
        Screen screen = Screen.builder().theatre(theatre).name("Audi 1").totalSeats(100).build();
        Movie movie = Movie.builder().title("Dune").durationMinutes(155).build();

        testShow = Show.builder()
                .screen(screen)
                .movie(movie)
                .showTime(Instant.now().plus(2, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(5, ChronoUnit.HOURS))
                .basePrice(new BigDecimal("200.00"))
                .status(ShowStatus.SCHEDULED)
                .availableSeats(100)
                .build();
        ReflectionTestUtils.setField(testShow, "id", 1L);

        Seat physicalSeat1 = Seat.builder().screen(screen).seatRow("A").seatNumber("A2").seatType(SeatType.REGULAR).build();
        ReflectionTestUtils.setField(physicalSeat1, "id", 20L);

        Seat physicalSeat2 = Seat.builder().screen(screen).seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build();
        ReflectionTestUtils.setField(physicalSeat2, "id", 10L);

        seat1 = ShowSeat.builder().show(testShow).seat(physicalSeat1).price(new BigDecimal("200.00")).status(ShowSeatStatus.AVAILABLE).build();
        ReflectionTestUtils.setField(seat1, "id", 200L);

        seat2 = ShowSeat.builder().show(testShow).seat(physicalSeat2).price(new BigDecimal("200.00")).status(ShowSeatStatus.AVAILABLE).build();
        ReflectionTestUtils.setField(seat2, "id", 100L);
    }

    @Test
    @DisplayName("Should sort requested seat IDs in ascending order before querying pessimistic lock (eliminating deadlocks)")
    void shouldAcquirePessimisticLocksInAscendingSeatIdOrder() {
        // Request passes unordered seat IDs: [200, 100]
        CreateReservationRequest request = new CreateReservationRequest(1L, List.of(200L, 100L), "idemp-1");

        when(reservationRepository.findByIdempotencyKeyWithDetails("idemp-1")).thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(1L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));

        // Stub query: repository expects sorted list [100L, 200L]
        when(showSeatRepository.findByIdInWithPessimisticLock(eq(List.of(100L, 200L))))
                .thenReturn(List.of(seat2, seat1));

        when(reservationRepository.save(any(Reservation.class))).thenAnswer(inv -> {
            Reservation r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", 888L);
            return r;
        });

        ReservationResponse response = pessimisticStrategy.reserveSeats(request, 10L);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(888L);
        assertThat(response.status()).isEqualTo(ReservationStatus.HELD);

        // Verify that findByIdInWithPessimisticLock was called with sorted IDs [100L, 200L]
        ArgumentCaptor<Collection<Long>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(showSeatRepository).findByIdInWithPessimisticLock(captor.capture());
        assertThat(captor.getValue()).containsExactly(100L, 200L);
    }

    @Test
    @DisplayName("Should safely retry when transient PessimisticLockingFailureException occurs and succeed on retry")
    void shouldRetryOnTransientLockTimeoutException() {
        CreateReservationRequest request = new CreateReservationRequest(1L, List.of(100L), "idemp-retry");

        when(reservationRepository.findByIdempotencyKeyWithDetails("idemp-retry")).thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(1L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));

        AtomicInteger callCount = new AtomicInteger(0);
        when(showSeatRepository.findByIdInWithPessimisticLock(eq(List.of(100L)))).thenAnswer(inv -> {
            if (callCount.incrementAndGet() == 1) {
                // Simulate transient lock timeout on attempt 1
                throw new PessimisticLockingFailureException("ORA-30006: resource busy; acquire with WAIT timeout expired");
            }
            // Success on attempt 2
            return List.of(seat2);
        });

        when(reservationRepository.save(any(Reservation.class))).thenAnswer(inv -> {
            Reservation r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", 999L);
            return r;
        });

        ReservationResponse response = pessimisticStrategy.reserveSeats(request, 10L);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(999L);
        assertThat(callCount.get()).isEqualTo(2); // Retried once and succeeded!
    }

    @Test
    @DisplayName("Should throw InvalidStateException when all retry attempts are exhausted")
    void shouldThrowWhenRetriesExhausted() {
        CreateReservationRequest request = new CreateReservationRequest(1L, List.of(100L), "idemp-fail");

        when(reservationRepository.findByIdempotencyKeyWithDetails("idemp-fail")).thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(1L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));

        when(showSeatRepository.findByIdInWithPessimisticLock(eq(List.of(100L))))
                .thenThrow(new PessimisticLockingFailureException("ORA-30006: resource busy; acquire with WAIT timeout expired"));

        assertThatThrownBy(() -> pessimisticStrategy.reserveSeats(request, 10L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Seat reservation could not be completed due to high concurrency lock contention");

        verify(showSeatRepository, times(3)).findByIdInWithPessimisticLock(eq(List.of(100L)));
    }

    @Test
    @DisplayName("Should reject already HELD or BOOKED seats with SeatUnavailableException (409)")
    void shouldRejectUnavailableSeats() {
        CreateReservationRequest request = new CreateReservationRequest(1L, List.of(100L), "idemp-unavail");

        when(reservationRepository.findByIdempotencyKeyWithDetails("idemp-unavail")).thenReturn(Optional.empty());
        when(showRepository.findByIdWithDetails(1L)).thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L)).thenReturn(Optional.of(testUser));

        // Seat is already booked
        seat2.setStatus(ShowSeatStatus.BOOKED);
        when(showSeatRepository.findByIdInWithPessimisticLock(eq(List.of(100L)))).thenReturn(List.of(seat2));

        assertThatThrownBy(() -> pessimisticStrategy.reserveSeats(request, 10L))
                .isInstanceOf(SeatUnavailableException.class)
                .hasMessageContaining("unavailable for show 1");
    }

    @Test
    @DisplayName("Should return existing reservation idempotently when idempotencyKey matches")
    void shouldReplayIdempotently() {
        CreateReservationRequest request = new CreateReservationRequest(1L, List.of(100L), "idemp-existing");

        Reservation existing = Reservation.builder()
                .reservationToken("tok-existing")
                .idempotencyKey("idemp-existing")
                .user(testUser)
                .show(testShow)
                .status(ReservationStatus.HELD)
                .totalAmount(new BigDecimal("200.00"))
                .expiresAt(Instant.now().plus(5, ChronoUnit.MINUTES))
                .build();
        ReflectionTestUtils.setField(existing, "id", 777L);

        when(reservationRepository.findByIdempotencyKeyWithDetails("idemp-existing"))
                .thenReturn(Optional.of(existing));

        ReservationResponse response = pessimisticStrategy.reserveSeats(request, 10L);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(777L);
        assertThat(response.idempotencyKey()).isEqualTo("idemp-existing");
    }
}
