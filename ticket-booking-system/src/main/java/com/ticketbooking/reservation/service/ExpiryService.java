package com.ticketbooking.reservation.service;

import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.common.metrics.BookingMetricsService;
import com.ticketbooking.messaging.event.ReservationExpired;
import com.ticketbooking.messaging.outbox.OutboxService;
import io.micrometer.core.instrument.Timer;
import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Scheduled background service for reclaiming expired temporary reservation holds.
 *
 * <p>Design Choices & Multi-Instance Safety:</p>
 * <ul>
 *   <li><b>Bounded Batch Processing:</b> Queries expired candidates in fixed-size chunks (default: 200)
 *       using PageRequest, preventing memory exhaustion and long-running transaction locks.</li>
 *   <li><b>Independent Transaction per Reservation:</b> Each reservation is expired inside its own
 *       isolated transaction (`REQUIRES_NEW`). If the server restarts mid-sweep, already-expired reservations
 *       remain committed, and remaining ones will be picked up on the next tick with zero data corruption.</li>
 *   <li><b>Conditional UPDATE Multi-Instance Safety:</b> Uses atomic conditional UPDATE:
 *       <pre>{@code
 *       UPDATE reservations
 *       SET status = 'EXPIRED'
 *       WHERE id = :id AND status = 'HELD' AND expires_at < :now
 *       }</pre>
 *       When multiple worker instances or nodes process the same expired batch concurrently, only ONE instance
 *       obtains affected_rows == 1. The other instances get 0 and safely skip seat release.</li>
 *   <li><b>Payment Callback vs Expiry Race Safety:</b> Both operations perform atomic conditional updates.
 *       Payment requires {@code status = 'HELD' AND expires_at >= :now}. If payment commits first, expiry sees
 *       status != 'HELD' and yields. If expiry commits first, payment sees status != 'HELD' and rejects the charge.
 *       Neither can double-win.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpiryService {

    private final ReservationRepository reservationRepository;
    private final ShowSeatRepository showSeatRepository;
    private final ShowRepository showRepository;
    private final ReservationProperties reservationProperties;
    private final PlatformTransactionManager transactionManager;

    @Autowired(required = false)
    private BookingRepository bookingRepository;

    @Autowired(required = false)
    private OutboxService outboxService;

    @Autowired(required = false)
    private BookingMetricsService metricsService;

    /**
     * Periodic scheduled sweep reclaiming expired holds.
     * Fixed delay runs every 10 seconds by default (configurable via reservation.expiry.fixed-delay-ms).
     */
    @Scheduled(fixedDelayString = "${reservation.expiry.fixed-delay-ms:10000}")
    public void processExpiredReservations() {
        if (!reservationProperties.getExpiry().isEnabled()) {
            log.trace("Reservation expiry processing is disabled by configuration");
            return;
        }

        try {
            int processedCount = processExpiredBatch();
            if (processedCount > 0) {
                log.info("Expired reservation sweep finished. Successfully processed {} reservations.", processedCount);
            }
        } catch (Exception ex) {
            log.error("Unexpected error during scheduled reservation expiry sweep: {}", ex.getMessage(), ex);
        }
    }

    /**
     * Fetches and processes up to one batch of expired reservations.
     * Returns the number of successfully expired reservations.
     */
    public int processExpiredBatch() {
        Timer.Sample timerSample = (metricsService != null) ? metricsService.startTimer() : null;
        try {
            int batchSize = reservationProperties.getExpiry().getBatchSize();
            Instant now = Instant.now();

            // 1. Fetch expired reservation candidate IDs in bounded batch
            List<Long> candidateIds = reservationRepository.findExpiredCandidateIds(now, PageRequest.of(0, batchSize));

            if (candidateIds.isEmpty()) {
                return 0;
            }

            log.debug("Found {} expired reservation candidate(s) to process (batch limit: {})",
                    candidateIds.size(), batchSize);

            int successCount = 0;
            TransactionTemplate requiresNewTemplate = new TransactionTemplate(transactionManager);
            requiresNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

            // 2. Process each reservation in its own isolated transaction boundary
            for (Long reservationId : candidateIds) {
                try {
                    boolean expired = Boolean.TRUE.equals(
                            requiresNewTemplate.execute(status -> expireSingleReservation(reservationId, Instant.now()))
                    );
                    if (expired) {
                        successCount++;
                    }
                } catch (Exception ex) {
                    log.error("Failed to expire reservation ID {}: {}", reservationId, ex.getMessage(), ex);
                    // Continues loop: one failure does not halt processing of other reservations
                }
            }

            if (metricsService != null && successCount > 0) {
                metricsService.recordReservationsExpired(successCount);
            }
            return successCount;
        } finally {
            if (metricsService != null) {
                metricsService.recordExpiryBatchDuration(timerSample);
            }
        }
    }

    /**
     * Atomically expires a single reservation and releases its seats within a single transaction.
     * Returns true if this worker successfully transitioned the reservation, false if another worker
     * or a concurrent payment callback already processed it.
     */
    public boolean expireSingleReservation(Long reservationId, Instant now) {
        // Step 1: Atomic state transition of Reservation: HELD -> EXPIRED
        // If another instance or payment callback won the race, affectedRows is 0.
        int updated = reservationRepository.expireReservationConditionally(reservationId, now);
        if (updated == 0) {
            log.debug("Reservation {} was already transitioned or renewed (race detected); skipping expiry", reservationId);
            return false;
        }

        // Step 2: Atomic release of associated ShowSeats back to AVAILABLE
        int releasedSeats = showSeatRepository.releaseSeatsForExpiredReservation(reservationId, now);

        // Step 3: Increment availableSeats counter on Show entity & expire any PENDING_PAYMENT booking
        Optional<Reservation> resOpt = reservationRepository.findById(reservationId);
        resOpt.ifPresent(reservation -> {
            if (reservation.getShow() != null && releasedSeats > 0) {
                var show = reservation.getShow();
                show.setAvailableSeats(show.getAvailableSeats() + releasedSeats);
                showRepository.save(show);
            }
            if (outboxService != null) {
                outboxService.enqueue("RESERVATION", ReservationExpired.of(
                        reservationId,
                        reservation.getUser() != null ? reservation.getUser().getId() : null,
                        reservation.getTotalAmount(),
                        reservation.getShow() != null ? reservation.getShow().getId() : null,
                        releasedSeats
                ));
            }
        });

        if (bookingRepository != null) {
            bookingRepository.findByReservationId(reservationId)
                    .ifPresent(b -> bookingRepository.expireBookingConditionally(b.getId(), now));
        }

        log.info("Expired reservation {} and released {} seat(s) back to AVAILABLE", reservationId, releasedSeats);
        return true;
    }

    /**
     * Simulates or executes payment callback confirmation with atomic conditional transition.
     * Prevents race condition where payment arrives concurrently with expiry.
     * Returns true if payment won and confirmed the reservation; false if reservation was already EXPIRED.
     */
    public boolean confirmPaymentCallback(Long reservationId, Instant now) {
        TransactionTemplate requiresNewTemplate = new TransactionTemplate(transactionManager);
        requiresNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        return Boolean.TRUE.equals(requiresNewTemplate.execute(status -> {
            int updated = reservationRepository.confirmReservationConditionally(reservationId, now);
            if (updated == 0) {
                log.warn("Payment callback rejected: Reservation {} is already EXPIRED or CANCELLED", reservationId);
                return false;
            }
            log.info("Payment callback confirmed reservation {}", reservationId);
            return true;
        }));
    }
}
