package com.ticketbooking.reservation.service;

import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationSeat;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.mapper.ReservationMapper;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.repository.ReservationSeatRepository;
import com.ticketbooking.reservation.service.impl.JvmLockSeatReservationStrategy;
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
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Concurrency test demonstrating that JvmLockSeatReservationStrategy successfully
 * protects against race conditions and double bookings within a SINGLE JVM instance.
 */
@ExtendWith(MockitoExtension.class)
class JvmLockSingleConcurrencyUnitTest {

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
    private JvmLockSeatReservationStrategy jvmLockStrategy;

    private User testUser;
    private Show testShow;
    private ShowSeat targetSeat;

    @BeforeEach
    void setUp() {
        reservationProperties = new ReservationProperties();
        reservationProperties.setHoldDuration(Duration.ofMinutes(5));

        // Use a direct executing TransactionTemplate that executes callback inline
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionTemplate transactionTemplate = new TransactionTemplate(txManager) {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };

        jvmLockStrategy = new JvmLockSeatReservationStrategy(
                reservationRepository,
                reservationSeatRepository,
                showSeatRepository,
                showRepository,
                userRepository,
                reservationProperties,
                reservationMapper,
                transactionTemplate
        );

        testUser = User.builder()
                .email("customer@cinema.com")
                .fullName("Test Customer")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(testUser, "id", 10L);

        Theatre theatre = Theatre.builder().name("PVR").city("Bengaluru").build();
        Screen screen = Screen.builder().theatre(theatre).name("Screen 1").totalSeats(100).build();
        Movie movie = Movie.builder().title("Interstellar").durationMinutes(169).build();

        testShow = Show.builder()
                .screen(screen)
                .movie(movie)
                .showTime(Instant.now().plus(2, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(5, ChronoUnit.HOURS))
                .basePrice(new BigDecimal("250.00"))
                .status(ShowStatus.SCHEDULED)
                .availableSeats(100)
                .build();
        ReflectionTestUtils.setField(testShow, "id", 1L);

        Seat physicalSeat = Seat.builder()
                .screen(screen)
                .seatRow("A")
                .seatNumber("A1")
                .seatType(SeatType.PREMIUM)
                .build();
        ReflectionTestUtils.setField(physicalSeat, "id", 50L);

        targetSeat = ShowSeat.builder()
                .show(testShow)
                .seat(physicalSeat)
                .price(new BigDecimal("350.00"))
                .status(ShowSeatStatus.AVAILABLE)
                .build();
        ReflectionTestUtils.setField(targetSeat, "id", 100L);
    }

    @Test
    @DisplayName("Single-JVM Concurrency Test: 10 parallel threads attempting to reserve the exact same seat on the same show; JVM lock serializes execution so exactly 1 succeeds and 9 fail with 409")
    void shouldSafelyHandleSingleJvmConcurrentSeatAcquisition() throws InterruptedException {
        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);

        // Stub repository lookups
        when(reservationRepository.findByIdempotencyKeyWithDetails(any()))
                .thenReturn(Optional.empty()); // Every thread has a unique idempotency key
        when(showRepository.findByIdWithDetails(1L))
                .thenReturn(Optional.of(testShow));
        when(userRepository.findById(10L))
                .thenReturn(Optional.of(testUser));
        when(showSeatRepository.findByIdInWithSeats(eq(List.of(100L))))
                .thenReturn(List.of(targetSeat));

        AtomicLong reservationIdSeq = new AtomicLong(1000L);
        when(reservationRepository.save(any(Reservation.class))).thenAnswer(inv -> {
            Reservation r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", reservationIdSeq.incrementAndGet());
            return r;
        });

        List<Future<Object>> futures = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            final String idempotencyKey = "key-" + UUID.randomUUID();
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await(); // Synchronize all threads to fire at the exact same instant
                CreateReservationRequest request = new CreateReservationRequest(1L, List.of(100L), idempotencyKey);
                return jvmLockStrategy.reserveSeats(request, 10L);
            }));
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Fire all 10 threads simultaneously

        int successCount = 0;
        int seatUnavailableCount = 0;

        for (Future<Object> future : futures) {
            try {
                Object result = future.get();
                if (result instanceof ReservationResponse) {
                    successCount++;
                }
            } catch (ExecutionException e) {
                if (e.getCause() instanceof SeatUnavailableException) {
                    seatUnavailableCount++;
                } else {
                    throw new RuntimeException("Unexpected exception", e);
                }
            }
        }

        executor.shutdown();

        // Single-JVM Lock Guarantee:
        // Exactly ONE thread acquires the lock, holds the seat, and succeeds.
        // The remaining 9 threads see the seat is HELD and are cleanly rejected with 409 Conflict.
        assertThat(successCount).isEqualTo(1);
        assertThat(seatUnavailableCount).isEqualTo(9);

        // Verify targetSeat state: locked by the winning reservation
        assertThat(targetSeat.getStatus()).isEqualTo(ShowSeatStatus.HELD);
        assertThat(targetSeat.getReservationId()).isNotNull();
        assertThat(targetSeat.getHoldExpiresAt()).isNotNull();
    }
}
