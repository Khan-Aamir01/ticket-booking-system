package com.ticketbooking.common.state;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Centralized authority for state lifecycle transitions across the system.
 * Enforces allowed domain transitions in one place, rejecting illegal state mutations
 * with {@link InvalidStateException} (mapped to HTTP 409 Conflict).
 *
 * ==============================================================================
 *                     ALLOWED STATE TRANSITION MATRIX
 * ==============================================================================
 *
 * 1. RESERVATION STATE MACHINE:
 * +------------------+------------------+-----------------------------------------------+
 * | Current State    | Target State     | Business Trigger / Event                      |
 * +------------------+------------------+-----------------------------------------------+
 * | [Initial/New]    | HELD             | Checkout started: temporary hold placed       |
 * | HELD             | CONFIRMED        | Payment authorized: booking successfully placed|
 * | HELD             | EXPIRED          | Expiration deadline passed without payment    |
 * | HELD             | CANCELLED        | User or system voluntarily cancelled cart     |
 * | CONFIRMED        | (TERMINAL)       | Immutable: cannot expire or cancel via hold   |
 * | EXPIRED          | (TERMINAL)       | Immutable: cannot revive expired hold         |
 * | CANCELLED        | (TERMINAL)       | Immutable: cannot revive cancelled hold       |
 * +------------------+------------------+-----------------------------------------------+
 *
 * 2. SHOW SEAT STATE MACHINE:
 * +------------------+------------------+-----------------------------------------------+
 * | Current State    | Target State     | Business Trigger / Event                      |
 * +------------------+------------------+-----------------------------------------------+
 * | [Initial/New]    | AVAILABLE        | Show scheduled: seat initialized in inventory |
 * | AVAILABLE        | HELD             | Seat reserved for checkout with TTL deadline  |
 * | AVAILABLE        | BOOKED           | Direct booking (e.g. box office walk-in)      |
 * | HELD             | BOOKED           | Reservation confirmed: seat officially sold   |
 * | HELD             | AVAILABLE        | Hold expired or cancelled: released to pool   |
 * | HELD             | HELD             | Expired hold re-held by a new customer        |
 * | BOOKED           | (TERMINAL)       | Immutable: seat permanently occupied          |
 * +------------------+------------------+-----------------------------------------------+
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class StateTransitionEnforcer {

    /**
     * Validates and applies a state transition for a Reservation entity.
     *
     * @param currentStatus the current reservation status
     * @param targetStatus  the desired new status
     * @param reservationId the reservation ID (for error reporting)
     * @throws InvalidStateException if the transition is disallowed
     */
    public static void validateReservationTransition(
            ReservationStatus currentStatus,
            ReservationStatus targetStatus,
            Long reservationId
    ) {
        if (currentStatus == null || targetStatus == null) {
            throw new IllegalArgumentException("Reservation status cannot be null during transition");
        }

        if (!currentStatus.canTransitionTo(targetStatus)) {
            String errorMsg = String.format(
                    "Illegal reservation state transition from '%s' to '%s' for reservation ID %s. " +
                    "Allowed target states from '%s' are: %s",
                    currentStatus, targetStatus, reservationId != null ? reservationId : "NEW",
                    currentStatus, currentStatus.allowedNextStates()
            );
            log.warn(errorMsg);
            throw new InvalidStateException(errorMsg);
        }

        log.debug("Validated reservation state transition: {} -> {} for id: {}", currentStatus, targetStatus, reservationId);
    }

    /**
     * Validates and applies a state transition for a ShowSeat entity.
     *
     * @param currentStatus the current seat status
     * @param targetStatus  the desired new status
     * @param showSeatId    the show seat ID (for error reporting)
     * @throws InvalidStateException if the transition is disallowed
     */
    public static void validateShowSeatTransition(
            ShowSeatStatus currentStatus,
            ShowSeatStatus targetStatus,
            Long showSeatId
    ) {
        if (currentStatus == null || targetStatus == null) {
            throw new IllegalArgumentException("ShowSeat status cannot be null during transition");
        }

        if (!currentStatus.canTransitionTo(targetStatus)) {
            String errorMsg = String.format(
                    "Illegal show seat state transition from '%s' to '%s' for show seat ID %s. " +
                    "Allowed target states from '%s' are: %s",
                    currentStatus, targetStatus, showSeatId != null ? showSeatId : "NEW",
                    currentStatus, currentStatus.allowedNextStates()
            );
            log.warn(errorMsg);
            throw new InvalidStateException(errorMsg);
        }

        log.debug("Validated show seat state transition: {} -> {} for id: {}", currentStatus, targetStatus, showSeatId);
    }
}
