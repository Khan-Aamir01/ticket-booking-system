package com.ticketbooking.common.state;

import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.payment.entity.PaymentStatus;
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
 *
 * 3. BOOKING STATE MACHINE:
 * +------------------+------------------+-----------------------------------------------+
 * | Current State    | Target State     | Business Trigger / Event                      |
 * +------------------+------------------+-----------------------------------------------+
 * | [Initial/New]    | PENDING_PAYMENT  | Booking order created from valid HELD hold    |
 * | PENDING_PAYMENT  | CONFIRMED        | Payment captured and authorized               |
 * | PENDING_PAYMENT  | FAILED           | Payment declined / authorization error        |
 * | PENDING_PAYMENT  | EXPIRED          | Checkout window expired without payment       |
 * | PENDING_PAYMENT  | CANCELLED        | Customer or system cancelled pending order    |
 * | CONFIRMED        | CANCELLED        | Confirmed order cancelled with refund         |
 * | FAILED           | (TERMINAL)       | Immutable: failed booking order               |
 * | EXPIRED          | (TERMINAL)       | Immutable: expired booking order              |
 * | CANCELLED        | (TERMINAL)       | Immutable: cancelled order                    |
 * +------------------+------------------+-----------------------------------------------+
 *
 * 4. PAYMENT ATTEMPT STATE MACHINE:
 * +-----------------+------------------+-----------------------------------------------+
 * | Current State   | Target State     | Business Trigger / Event                      |
 * +-----------------+------------------+-----------------------------------------------+
 * | [Initial/New]   | INITIATED        | Payment attempt persisted before gateway call |
 * | INITIATED       | PENDING          | Async gateway / lost response awaiting webhook|
 * | INITIATED       | SUCCESS          | Synchronous gateway payment capture           |
 * | INITIATED       | FAILED           | Synchronous gateway decline / error           |
 * | INITIATED       | REFUND_REQUIRED  | Capture raced with expired/reassigned hold    |
 * | PENDING         | SUCCESS          | Webhook/reconciler confirms capture           |
 * | PENDING         | FAILED           | Webhook/reconciler reports decline/failure    |
 * | PENDING         | REFUND_REQUIRED  | Late capture after expiry / seat reassignment |
 * | SUCCESS         | REFUND_REQUIRED  | Post-confirmation cancellation initiated      |
 * | SUCCESS         | REFUNDED         | Direct refund settled                         |
 * | REFUND_REQUIRED | REFUNDED         | Gateway refund completed via compensation     |
 * | FAILED          | (TERMINAL)       | Immutable: use a new attempt row for retry    |
 * | REFUNDED        | (TERMINAL)       | Immutable: refunded payment                   |
 * +-----------------+------------------+-----------------------------------------------+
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

    /**
     * Validates and applies a state transition for a Booking entity.
     *
     * @param currentStatus the current booking status
     * @param targetStatus  the desired new status
     * @param bookingId     the booking ID (for error reporting)
     * @throws InvalidStateException if the transition is disallowed
     */
    public static void validateBookingTransition(
            com.ticketbooking.booking.entity.BookingStatus currentStatus,
            com.ticketbooking.booking.entity.BookingStatus targetStatus,
            Long bookingId
    ) {
        if (currentStatus == null || targetStatus == null) {
            throw new IllegalArgumentException("Booking status cannot be null during transition");
        }

        if (!currentStatus.canTransitionTo(targetStatus)) {
            String errorMsg = String.format(
                    "Illegal booking state transition from '%s' to '%s' for booking ID %s. " +
                    "Allowed target states from '%s' are: %s",
                    currentStatus, targetStatus, bookingId != null ? bookingId : "NEW",
                    currentStatus, currentStatus.allowedNextStates()
            );
            log.warn(errorMsg);
            throw new InvalidStateException(errorMsg);
        }

        log.debug("Validated booking state transition: {} -> {} for id: {}", currentStatus, targetStatus, bookingId);
    }

    /**
     * Validates and applies a state transition for a Payment attempt entity.
     *
     * @param currentStatus the current payment status
     * @param targetStatus  the desired new status
     * @param paymentId     the payment ID (for error reporting)
     * @throws InvalidStateException if the transition is disallowed
     */
    public static void validatePaymentTransition(
            PaymentStatus currentStatus,
            PaymentStatus targetStatus,
            Long paymentId
    ) {
        if (currentStatus == null || targetStatus == null) {
            throw new IllegalArgumentException("Payment status cannot be null during transition");
        }

        if (!currentStatus.canTransitionTo(targetStatus)) {
            String errorMsg = String.format(
                    "Illegal payment state transition from '%s' to '%s' for payment ID %s. " +
                    "Allowed target states from '%s' are: %s",
                    currentStatus, targetStatus, paymentId != null ? paymentId : "NEW",
                    currentStatus, currentStatus.allowedNextStates()
            );
            log.warn(errorMsg);
            throw new InvalidStateException(errorMsg);
        }

        log.debug("Validated payment state transition: {} -> {} for id: {}", currentStatus, targetStatus, paymentId);
    }
}
