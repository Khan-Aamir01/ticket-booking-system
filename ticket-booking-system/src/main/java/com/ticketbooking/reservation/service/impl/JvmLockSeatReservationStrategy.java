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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * SeatReservationStrategy variant that protects seat acquisition with a {@link ReentrantLock}
 * keyed per show in JVM memory.
 *
 * <p>Architectural Scope & Limitation:</p>
 * This strategy cleanly prevents race conditions in a <b>single-JVM instance</b> because all
 * threads within the JVM process share the same {@link ConcurrentHashMap} of {@link ReentrantLock}s.
 * However, this lock is strictly confined to a single JVM's heap memory address space and provides
 * <b>ZERO protection</b> across multiple distributed application nodes sharing the same database.
 */
@Slf4j
@Service("jvmLockSeatReservationStrategy")
@RequiredArgsConstructor
public class JvmLockSeatReservationStrategy implements SeatReservationStrategy {

    public static final String STRATEGY_NAME = "JVM_REENTRANT_LOCK";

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

    /**
     * In-memory striped locks keyed per show ID.
     * Fair locks ensure FIFO fairness under high concurrent thread contention.
     */
    private final ConcurrentHashMap<Long, ReentrantLock> showLocks = new ConcurrentHashMap<>();

    @Override
    public String getStrategyName() {
        return STRATEGY_NAME;
    }

    @Override
    public ReservationResponse reserveSeats(CreateReservationRequest request, Long userId) {
        ReentrantLock lock = showLocks.computeIfAbsent(request.showId(), id -> new ReentrantLock(true));

        lock.lock();
        try {
            // CRITICAL: Database transaction MUST execute and commit INSIDE the lock boundary.
            // If the transaction commits outside the lock, another thread could acquire the lock
            // before commit and read stale database state, causing double-booking.
            return transactionTemplate.execute(status -> executeSeatAcquisition(request, userId));
        } finally {
            lock.unlock();
        }
    }

    private ReservationResponse executeSeatAcquisition(CreateReservationRequest request, Long userId) {
        Instant now = Instant.now();

        // 1. Idempotency Check: Exactly-once reservation placement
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

        // 2. Validate Show exists and is scheduled
        Show show = showRepository.findByIdWithDetails(request.showId())
                .orElseThrow(() -> new ResourceNotFoundException("Show", request.showId()));

        if (show.getStatus() != ShowStatus.SCHEDULED) {
            throw new InvalidStateException("Cannot reserve seats for show in status: " + show.getStatus());
        }

        // 3. Validate User exists
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));

        // 4. Fetch requested show_seats in a single query
        List<ShowSeat> requestedSeats = showSeatRepository.findByIdInWithSeats(request.showSeatIds());
        if (requestedSeats.size() != request.showSeatIds().size()) {
            throw new ResourceNotFoundException("One or more requested show seats could not be found");
        }

        // Verify all seats belong to the requested show
        boolean foreignShowSeats = requestedSeats.stream()
                .anyMatch(s -> !Objects.equals(s.getShow().getId(), show.getId()));
        if (foreignShowSeats) {
            throw new InvalidStateException("One or more selected seats do not belong to show ID: " + show.getId());
        }

        // 5. Check Seat Availability
        List<String> unavailableSeats = new ArrayList<>();
        for (ShowSeat seat : requestedSeats) {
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
        BigDecimal totalAmount = requestedSeats.stream()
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

        // 8. Place Hold on each ShowSeat and create ReservationSeat line items
        for (ShowSeat seat : requestedSeats) {
            seat.hold(savedReservation.getId(), expiresAt);

            ReservationSeat reservationSeat = ReservationSeat.builder()
                    .reservation(savedReservation)
                    .showSeat(seat)
                    .price(seat.getPrice())
                    .build();

            savedReservation.addReservationSeat(reservationSeat);
        }

        showSeatRepository.saveAll(requestedSeats);

        // Update available seats count on show atomically in DB
        showRepository.decrementAvailableSeats(show.getId(), requestedSeats.size());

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

        log.info("Successfully acquired hold on {} seats for show {} under reservation {} (expires: {})",
                requestedSeats.size(), show.getId(), savedReservation.getId(), expiresAt);

        return reservationMapper.toResponse(savedReservation);
    }
}
