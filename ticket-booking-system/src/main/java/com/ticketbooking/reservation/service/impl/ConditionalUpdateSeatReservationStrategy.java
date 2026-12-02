package com.ticketbooking.reservation.service.impl;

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
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Strategy implementation Variant C: Atomic Conditional UPDATE.
 *
 * <p>Concurrency Guarantees:</p>
 * <ul>
 *   <li><b>Atomic Check-and-Mutate in Database:</b> Issues a single conditional UPDATE query:
 *       <pre>{@code
 *       UPDATE show_seats
 *       SET status='HELD', reservation_id=?, hold_expires_at=?, version=version+1
 *       WHERE show_id=? AND id IN (...) AND (status='AVAILABLE' OR (status='HELD' AND hold_expires_at < :now))
 *       }</pre>
 *   </li>
 *   <li><b>Zero Explicit Read Locks:</b> Eliminates SELECT ... FOR UPDATE round trips.</li>
 *   <li><b>All-or-Nothing Guarantee:</b> If updated rows != requested seats count, throws
 *       {@link SeatUnavailableException} rolling back the entire transaction.</li>
 *   <li><b>Unique Idempotency Key Handling:</b> Enforces unique (user_id, idempotency_key). If a repeated
 *       key is received or a concurrent race condition occurs, catches the unique constraint violation
 *       and safely returns the winning reservation.</li>
 * </ul>
 */
@Slf4j
@Service("conditionalUpdateSeatReservationStrategy")
@RequiredArgsConstructor
public class ConditionalUpdateSeatReservationStrategy implements SeatReservationStrategy {

    public static final String STRATEGY_NAME = "CONDITIONAL_UPDATE";

    private final ReservationRepository reservationRepository;
    private final ReservationSeatRepository reservationSeatRepository;
    private final ShowSeatRepository showSeatRepository;
    private final ShowRepository showRepository;
    private final UserRepository userRepository;
    private final ReservationProperties reservationProperties;
    private final ReservationMapper reservationMapper;

    @Autowired(required = false)
    private OutboxService outboxService;

    @Override
    public String getStrategyName() {
        return STRATEGY_NAME;
    }

    @Override
    @Transactional
    public ReservationResponse reserveSeats(CreateReservationRequest request, Long userId) {
        Instant now = Instant.now();

        // 1. Canonical Ascending Sorting: Deduplicate and sort IDs
        List<Long> sortedSeatIds = request.showSeatIds().stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();

        if (sortedSeatIds.isEmpty()) {
            throw new InvalidStateException("At least one seat must be selected for reservation");
        }

        // 2. Pre-Check Idempotency for this user
        Optional<Reservation> existingReservation = reservationRepository
                .findByUserIdAndIdempotencyKeyWithDetails(userId, request.idempotencyKey());
        if (existingReservation.isPresent()) {
            Reservation res = existingReservation.get();
            log.info("Idempotent replay: Returning existing reservation {} for user {} key {}",
                    res.getId(), userId, request.idempotencyKey());
            return reservationMapper.toResponse(res);
        }

        // 3. Validate Show is Bookable (exists, not cancelled, not started)
        Show show = showRepository.findByIdWithDetails(request.showId())
                .orElseThrow(() -> new ResourceNotFoundException("Show", request.showId()));

        if (show.getStatus() == ShowStatus.CANCELLED) {
            throw new InvalidStateException("Cannot reserve seats for cancelled show ID: " + show.getId());
        }

        if (show.getStatus() != ShowStatus.SCHEDULED) {
            throw new InvalidStateException("Cannot reserve seats for show in status: " + show.getStatus());
        }

        if (show.getShowTime() != null && show.getShowTime().isBefore(now)) {
            throw new InvalidStateException("Cannot reserve seats for a show that has already started (showTime: %s, now: %s)"
                    .formatted(show.getShowTime(), now));
        }

        // 4. Validate User
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));

        // 5. Pre-fetch seat entities to verify they belong to the show's screen and compute price
        List<ShowSeat> requestedSeats = showSeatRepository.findByIdInWithSeats(sortedSeatIds);
        if (requestedSeats.size() != sortedSeatIds.size()) {
            throw new ResourceNotFoundException("One or more requested show seats could not be found");
        }

        // Verify seats belong to this show and this show's screen
        Long showScreenId = (show.getScreen() != null) ? show.getScreen().getId() : null;
        for (ShowSeat ss : requestedSeats) {
            if (!Objects.equals(ss.getShow().getId(), show.getId())) {
                throw new InvalidStateException("Show seat ID %d does not belong to show ID: %d"
                        .formatted(ss.getId(), show.getId()));
            }
            if (showScreenId != null && (ss.getSeat() == null || ss.getSeat().getScreen() == null ||
                    !Objects.equals(ss.getSeat().getScreen().getId(), showScreenId))) {
                throw new InvalidStateException("Show seat ID %d does not belong to the show's screen ID: %d"
                        .formatted(ss.getId(), showScreenId));
            }
        }

        // 6. Calculate total amount & expiration deadline
        BigDecimal totalAmount = requestedSeats.stream()
                .map(ShowSeat::getPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Instant expiresAt = now.plus(reservationProperties.getHoldDuration());
        String token = UUID.randomUUID().toString();

        // 7. Create Reservation record in HELD state
        Reservation reservation = Reservation.builder()
                .reservationToken(token)
                .idempotencyKey(request.idempotencyKey())
                .user(user)
                .show(show)
                .status(ReservationStatus.HELD)
                .totalAmount(totalAmount)
                .expiresAt(expiresAt)
                .build();

        Reservation savedReservation;
        try {
            savedReservation = reservationRepository.saveAndFlush(reservation);
        } catch (DataIntegrityViolationException dive) {
            // Concurrent race condition: Another concurrent thread with the exact same (user_id, idempotency_key)
            // committed just ahead of us. Catch the unique constraint violation and return the winner.
            log.warn("Unique constraint violation on (user_id={}, idempotency_key={}). Reading winner transaction.",
                    userId, request.idempotencyKey());
            return reservationRepository.findByUserIdAndIdempotencyKeyWithDetails(userId, request.idempotencyKey())
                    .map(reservationMapper::toResponse)
                    .orElseThrow(() -> dive);
        }

        // 8. Execute Atomic Conditional UPDATE in database
        int updatedRows = showSeatRepository.acquireSeatsConditionally(
                show.getId(),
                sortedSeatIds,
                savedReservation.getId(),
                expiresAt,
                now
        );

        log.debug("Conditional UPDATE for show {} seats {}: expected={}, updated={}",
                show.getId(), sortedSeatIds, sortedSeatIds.size(), updatedRows);

        // 9. All-or-nothing check: If updatedRows != requestedSeats.size(), throw SeatUnavailableException.
        // Spring's @Transactional automatically rolls back the transaction, discarding the inserted Reservation
        // and reverting any partial updates without leaving phantom holds.
        if (updatedRows != sortedSeatIds.size()) {
            log.warn("Conditional UPDATE failed for show {}: requested {} seats, but only {} were acquired",
                    show.getId(), sortedSeatIds.size(), updatedRows);

            List<String> seatLabels = requestedSeats.stream()
                    .map(s -> s.getSeat().getSeatRow() + s.getSeat().getSeatNumber())
                    .toList();

            throw new SeatUnavailableException(show.getId(), seatLabels);
        }

        // 10. Link ReservationSeats line items
        for (ShowSeat seat : requestedSeats) {
            ReservationSeat reservationSeat = ReservationSeat.builder()
                    .reservation(savedReservation)
                    .showSeat(seat)
                    .price(seat.getPrice())
                    .build();

            savedReservation.addReservationSeat(reservationSeat);
        }

        // Update cached available seats count on Show atomically in DB
        showRepository.decrementAvailableSeats(show.getId(), sortedSeatIds.size());

        if (outboxService != null) {
            outboxService.enqueue("RESERVATION", ReservationCreated.of(
                    savedReservation.getId(),
                    userId,
                    totalAmount,
                    show.getId(),
                    sortedSeatIds,
                    expiresAt
            ));
        }

        log.info("Acquired {} seats for show {} under reservation {} using CONDITIONAL_UPDATE (expires: {})",
                updatedRows, show.getId(), savedReservation.getId(), expiresAt);

        return reservationMapper.toResponse(savedReservation);
    }
}
