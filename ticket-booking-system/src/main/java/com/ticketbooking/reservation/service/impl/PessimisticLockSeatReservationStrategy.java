package com.ticketbooking.reservation.service.impl;

import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.messaging.event.ReservationCreated;
import com.ticketbooking.messaging.outbox.OutboxService;
import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationSeat;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.mapper.ReservationMapper;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.repository.ReservationSeatRepository;
import com.ticketbooking.reservation.service.SeatReservationStrategy;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.repository.UserRepository;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Strategy implementation using JPA {@code @Lock(LockModeType.PESSIMISTIC_WRITE)} (SELECT ... FOR UPDATE).
 *
 * <p>Concurrency Guarantees:</p>
 * <ul>
 *   <li><b>Row-Level Database Locking:</b> Coordinates across ALL distributed application nodes/pods
 *       directly within the Oracle Database engine.</li>
 *   <li><b>Sorted Lock Order:</b> Sorts all requested seat IDs in ascending numerical order prior to
 *       issuing the query, breaking circular wait conditions and mathematically preventing deadlocks.</li>
 *   <li><b>Lock Timeout & Safe Retry:</b> Implements a 3-second query timeout hint and safe exponential
 *       backoff retry for transient lock contention / deadlock exceptions.</li>
 * </ul>
 */
@Slf4j
@Service("pessimisticLockSeatReservationStrategy")
@RequiredArgsConstructor
public class PessimisticLockSeatReservationStrategy implements SeatReservationStrategy {

    public static final String STRATEGY_NAME = "PESSIMISTIC_WRITE";

    private static final int MAX_RETRY_ATTEMPTS = 3;
    private static final long INITIAL_BACKOFF_MS = 80L;
    private static final double BACKOFF_MULTIPLIER = 2.0;

    private final ReservationRepository reservationRepository;
    private final ReservationSeatRepository reservationSeatRepository;
    private final ShowSeatRepository showSeatRepository;
    private final ShowRepository showRepository;
    private final UserRepository userRepository;
    private final ReservationProperties reservationProperties;
    private final ReservationMapper reservationMapper;
    private final TransactionTemplate transactionTemplate;

    @Autowired(required = false)
    private OutboxService outboxService;

    @Override
    public String getStrategyName() {
        return STRATEGY_NAME;
    }

    @Override
    public ReservationResponse reserveSeats(CreateReservationRequest request, Long userId) {
        // Enforce ascending seat ID order:
        // Sorting IDs canonically (A < B < C) ensures every concurrent transaction requests
        // row locks in the exact same sequence, eliminating Coffman's circular wait condition.
        List<Long> sortedSeatIds = request.showSeatIds().stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();

        CreateReservationRequest canonicalRequest = new CreateReservationRequest(
                request.showId(),
                sortedSeatIds,
                request.idempotencyKey()
        );

        int attempt = 0;
        long backoffMs = INITIAL_BACKOFF_MS;

        while (true) {
            attempt++;
            try {
                // Each retry runs in a clean transaction boundary
                return transactionTemplate.execute(status -> executeSeatAcquisition(canonicalRequest, userId));
            } catch (PessimisticLockingFailureException |
                     LockTimeoutException | PessimisticLockException ex) {

                log.warn("Pessimistic lock contention/timeout for show {} (attempt {}/{}): {}",
                        request.showId(), attempt, MAX_RETRY_ATTEMPTS, ex.getMessage());

                if (attempt >= MAX_RETRY_ATTEMPTS) {
                    log.error("Exhausted all {} retry attempts for show {}", MAX_RETRY_ATTEMPTS, request.showId());
                    throw new InvalidStateException("Seat reservation could not be completed due to high concurrency lock contention. Please try again.");
                }

                applyBackoffWithJitter(backoffMs);
                backoffMs = (long) (backoffMs * BACKOFF_MULTIPLIER);
            }
        }
    }

    private ReservationResponse executeSeatAcquisition(CreateReservationRequest request, Long userId) {
        Instant now = Instant.now();

        // 1. Idempotency Check
        Optional<Reservation> existingReservation = reservationRepository.findByIdempotencyKeyWithDetails(request.idempotencyKey());
        if (existingReservation.isPresent()) {
            Reservation res = existingReservation.get();
            if (res.getUser().getId().equals(userId)) {
                log.info("Idempotent replay: Returning existing reservation {} for key {}", res.getId(), request.idempotencyKey());
                return reservationMapper.toResponse(res);
            } else {
                throw new DuplicateResourceException("Idempotency key '%s' has already been used by another transaction"
                        .formatted(request.idempotencyKey()));
            }
        }

        // 2. Validate Show
        Show show = showRepository.findByIdWithDetails(request.showId())
                .orElseThrow(() -> new ResourceNotFoundException("Show", request.showId()));

        if (show.getStatus() != ShowStatus.SCHEDULED) {
            throw new InvalidStateException("Cannot reserve seats for show in status: " + show.getStatus());
        }

        // 3. Validate User
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));

        // 4. Acquire Pessimistic Exclusive Row Locks (SELECT ... FOR UPDATE WAIT 3) in sorted seat ID order
        List<ShowSeat> lockedSeats = showSeatRepository.findByIdInWithPessimisticLock(request.showSeatIds());

        if (lockedSeats.size() != request.showSeatIds().size()) {
            throw new ResourceNotFoundException("One or more requested show seats could not be found");
        }

        boolean foreignShowSeats = lockedSeats.stream()
                .anyMatch(s -> !Objects.equals(s.getShow().getId(), show.getId()));
        if (foreignShowSeats) {
            throw new InvalidStateException("One or more selected seats do not belong to show ID: " + show.getId());
        }

        // 5. Evaluate Seat Availability under exclusive lock
        List<String> unavailableSeats = new ArrayList<>();
        for (ShowSeat seat : lockedSeats) {
            if (seat.getStatus() == ShowSeatStatus.BOOKED) {
                unavailableSeats.add(seat.getSeat().getSeatRow() + seat.getSeat().getSeatNumber());
            } else if ((seat.getStatus() == ShowSeatStatus.HELD || seat.getStatus() == ShowSeatStatus.LOCKED)
                    && !seat.isHoldExpired(now)) {
                unavailableSeats.add(seat.getSeat().getSeatRow() + seat.getSeat().getSeatNumber());
            }
        }

        if (!unavailableSeats.isEmpty()) {
            log.warn("Seats {} are unavailable for show {}", unavailableSeats, show.getId());
            throw new SeatUnavailableException(show.getId(), unavailableSeats);
        }

        // 6. Calculate total amount & expiration deadline
        BigDecimal totalAmount = lockedSeats.stream()
                .map(ShowSeat::getPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Instant expiresAt = now.plus(reservationProperties.getHoldDuration());
        String token = UUID.randomUUID().toString();

        // 7. Create Reservation
        Reservation reservation = Reservation.builder()
                .reservationToken(token)
                .idempotencyKey(request.idempotencyKey())
                .user(user)
                .show(show)
                .status(ReservationStatus.HELD)
                .totalAmount(totalAmount)
                .expiresAt(expiresAt)
                .build();

        Reservation savedReservation = reservationRepository.save(reservation);

        // 8. Place Hold on each ShowSeat and create line items
        for (ShowSeat seat : lockedSeats) {
            seat.hold(savedReservation.getId(), expiresAt);

            ReservationSeat reservationSeat = ReservationSeat.builder()
                    .reservation(savedReservation)
                    .showSeat(seat)
                    .price(seat.getPrice())
                    .build();

            savedReservation.addReservationSeat(reservationSeat);
        }

        showSeatRepository.saveAll(lockedSeats);

        // Update show available seats count atomically in DB
        showRepository.decrementAvailableSeats(show.getId(), lockedSeats.size());

        if (outboxService != null) {
            outboxService.enqueue("RESERVATION", ReservationCreated.of(
                    savedReservation.getId(),
                    userId,
                    totalAmount,
                    show.getId(),
                    request.showSeatIds(),
                    expiresAt
            ));
        }

        log.info("Acquired PESSIMISTIC_WRITE lock on {} seats for show {} under reservation {} (expires: {})",
                lockedSeats.size(), show.getId(), savedReservation.getId(), expiresAt);

        return reservationMapper.toResponse(savedReservation);
    }

    private void applyBackoffWithJitter(long baseMs) {
        // Full jitter algorithm: sleep random between 0 and baseMs
        long jitteredDelay = ThreadLocalRandom.current().nextLong(baseMs / 2, baseMs + 1);
        try {
            Thread.sleep(jitteredDelay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Lock retry backoff interrupted", e);
        }
    }
}
