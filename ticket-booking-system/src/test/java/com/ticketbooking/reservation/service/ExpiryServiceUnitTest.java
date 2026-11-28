package com.ticketbooking.reservation.service;

import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Task 15: ExpiryService Unit & Concurrency Tests")
class ExpiryServiceUnitTest {

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private ShowSeatRepository showSeatRepository;

    @Mock
    private ShowRepository showRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private ExpiryService expiryService;

    private ReservationProperties properties;

    @BeforeEach
    void setUp() {
        properties = new ReservationProperties();
        properties.getExpiry().setBatchSize(200);
        properties.getExpiry().setFixedDelayMs(10000);
        properties.getExpiry().setEnabled(true);
        ReflectionTestUtils.setField(expiryService, "reservationProperties", properties);

        // Mock transaction template execution to immediately execute callback
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @Test
    @DisplayName("Should release expired reservation and its seats in one transaction")
    void shouldReleaseExpiredReservationAndSeats() {
        // Arrange
        Instant now = Instant.now();
        Long reservationId = 101L;

        when(reservationRepository.findExpiredCandidateIds(any(Instant.class), eq(PageRequest.of(0, 200))))
                .thenReturn(List.of(reservationId));

        // Conditional update matches: row count 1
        when(reservationRepository.expireReservationConditionally(eq(reservationId), any(Instant.class)))
                .thenReturn(1);

        // Released 2 seats
        when(showSeatRepository.releaseSeatsForExpiredReservation(eq(reservationId), any(Instant.class)))
                .thenReturn(2);

        Show show = Show.builder().availableSeats(10).build();
        Reservation res = Reservation.builder().show(show).status(ReservationStatus.HELD).build();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(res));

        // Act
        int processed = expiryService.processExpiredBatch();

        // Assert
        assertThat(processed).isEqualTo(1);
        verify(reservationRepository).expireReservationConditionally(eq(reservationId), any(Instant.class));
        verify(showSeatRepository).releaseSeatsForExpiredReservation(eq(reservationId), any(Instant.class));
        verify(showRepository).save(show);
        assertThat(show.getAvailableSeats()).isEqualTo(12); // 10 + 2 released
    }

    @Test
    @DisplayName("Should keep unexpired reservations intact (candidate query filters by expires_at < now)")
    void shouldKeepUnexpiredReservationsIntact() {
        // When there are no candidates whose expires_at < now, candidate list is empty
        when(reservationRepository.findExpiredCandidateIds(any(Instant.class), eq(PageRequest.of(0, 200))))
                .thenReturn(List.of());

        int processed = expiryService.processExpiredBatch();

        assertThat(processed).isEqualTo(0);
        verify(reservationRepository, never()).expireReservationConditionally(any(), any());
        verify(showSeatRepository, never()).releaseSeatsForExpiredReservation(any(), any());
    }

    @Test
    @DisplayName("Should handle two concurrent workers on the same reservation: exactly one wins")
    void shouldPreventDoubleExpiryWhenTwoWorkersRace() {
        Long reservationId = 202L;
        Instant now = Instant.now();

        // Worker 1 executes: successfully transitions 1 row
        when(reservationRepository.expireReservationConditionally(eq(reservationId), any(Instant.class)))
                .thenReturn(1) // Worker 1 call
                .thenReturn(0); // Worker 2 call (already EXPIRED)

        when(showSeatRepository.releaseSeatsForExpiredReservation(eq(reservationId), any(Instant.class)))
                .thenReturn(2);

        Reservation res = Reservation.builder().status(ReservationStatus.HELD).build();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(res));

        // Worker 1 execution
        boolean worker1Result = expiryService.expireSingleReservation(reservationId, now);

        // Worker 2 execution (races on same ID)
        boolean worker2Result = expiryService.expireSingleReservation(reservationId, now);

        // Assert: Worker 1 succeeded, Worker 2 detected race condition and yielded
        assertThat(worker1Result).isTrue();
        assertThat(worker2Result).isFalse();

        // show_seats released exactly once
        verify(showSeatRepository, times(1)).releaseSeatsForExpiredReservation(eq(reservationId), any(Instant.class));
    }

    @Test
    @DisplayName("Should process bounded large batch (e.g., 200 items max)")
    void shouldProcessBoundedBatchUpToLimit() {
        List<Long> mockBatch = new ArrayList<>();
        for (long i = 1; i <= 200; i++) {
            mockBatch.add(i);
        }

        when(reservationRepository.findExpiredCandidateIds(any(Instant.class), eq(PageRequest.of(0, 200))))
                .thenReturn(mockBatch);

        when(reservationRepository.expireReservationConditionally(any(), any(Instant.class)))
                .thenReturn(1);
        when(showSeatRepository.releaseSeatsForExpiredReservation(any(), any(Instant.class)))
                .thenReturn(1);
        when(reservationRepository.findById(any())).thenReturn(Optional.empty());

        int processed = expiryService.processExpiredBatch();

        assertThat(processed).isEqualTo(200);
        verify(reservationRepository, times(200)).expireReservationConditionally(any(), any(Instant.class));
    }

    @Test
    @DisplayName("Should tolerate restart/failure mid-processing without corrupting remaining items")
    void shouldHandleFailureMidProcessingSafely() {
        List<Long> batch = List.of(301L, 302L, 303L);

        when(reservationRepository.findExpiredCandidateIds(any(Instant.class), eq(PageRequest.of(0, 200))))
                .thenReturn(batch);

        // 301 succeeds
        when(reservationRepository.expireReservationConditionally(eq(301L), any()))
                .thenReturn(1);
        // 302 throws unexpected runtime exception (e.g. DB connection reset)
        when(reservationRepository.expireReservationConditionally(eq(302L), any()))
                .thenThrow(new RuntimeException("Simulated connection timeout during mid-sweep restart"));
        // 303 succeeds
        when(reservationRepository.expireReservationConditionally(eq(303L), any()))
                .thenReturn(1);

        int processed = expiryService.processExpiredBatch();

        // 301 and 303 were committed independently; 302 failed safely without halting the batch
        assertThat(processed).isEqualTo(2);
    }

    @Test
    @DisplayName("Should ensure payment callback racing with expiry cannot both win")
    void shouldPreventPaymentAndExpiryBothWinning() {
        Long reservationId = 404L;
        Instant now = Instant.now();

        // Case A: Expiry wins first
        when(reservationRepository.expireReservationConditionally(eq(reservationId), any()))
                .thenReturn(1);
        when(reservationRepository.confirmReservationConditionally(eq(reservationId), any()))
                .thenReturn(0); // Cannot confirm because status is now EXPIRED!

        boolean expiryWon = expiryService.expireSingleReservation(reservationId, now);
        boolean paymentWon = expiryService.confirmPaymentCallback(reservationId, now);

        assertThat(expiryWon).isTrue();
        assertThat(paymentWon).isFalse();

        // Case B: Payment wins first
        when(reservationRepository.confirmReservationConditionally(eq(reservationId), any()))
                .thenReturn(1); // Payment confirmed HELD -> CONFIRMED
        when(reservationRepository.expireReservationConditionally(eq(reservationId), any()))
                .thenReturn(0); // Expiry fails because status is now CONFIRMED!

        boolean paymentWonCaseB = expiryService.confirmPaymentCallback(reservationId, now);
        boolean expiryWonCaseB = expiryService.expireSingleReservation(reservationId, now);

        assertThat(paymentWonCaseB).isTrue();
        assertThat(expiryWonCaseB).isFalse();
    }
}
