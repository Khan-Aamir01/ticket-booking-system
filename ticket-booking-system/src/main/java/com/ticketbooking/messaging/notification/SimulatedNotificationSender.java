package com.ticketbooking.messaging.notification;

import com.ticketbooking.common.util.LogMaskingUtils;
import com.ticketbooking.messaging.event.*;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Simulated Email + SMS notification dispatcher logging outbound customer messages
 * for each domain lifecycle event.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SimulatedNotificationSender implements NotificationSender {

    private final UserRepository userRepository;

    @Override
    public void sendNotification(DomainEvent event) {
        String recipient = resolveRecipient(event.userId());
        String summary = formatMessage(event);

        log.info("[NOTIFICATION][EMAIL] to={} eventId={} type={} aggregateId={} | {}",
                LogMaskingUtils.maskEmail(recipient), event.eventId(), event.eventType(), event.aggregateId(), summary);
        log.info("[NOTIFICATION][SMS] userId={} eventId={} type={} aggregateId={} | {}",
                event.userId(), event.eventId(), event.eventType(), event.aggregateId(), summary);
    }

    private String resolveRecipient(Long userId) {
        if (userId == null) {
            return "unknown-user";
        }
        return userRepository.findById(userId)
                .map(User::getEmail)
                .orElse("user-" + userId + "@ticketbooking.local");
    }

    private String formatMessage(DomainEvent event) {
        return switch (event) {
            case ReservationCreated e -> String.format(
                    "Seats %s held for show #%d (total=%s). Hold expires at %s.",
                    e.showSeatIds(), e.showId(), e.amount(), e.expiresAt());
            case ReservationExpired e -> String.format(
                    "Reservation #%s expired; %d seat(s) for show #%d were released.",
                    e.aggregateId(), e.releasedSeatCount(), e.showId());
            case BookingConfirmed e -> String.format(
                    "Booking %s CONFIRMED for show #%d (amount=%s, txn=%s).",
                    e.bookingReference(), e.showId(), e.amount(), e.transactionReference());
            case BookingCancelled e -> String.format(
                    "Booking %s CANCELLED (amount=%s, reason='%s', refundInitiated=%s).",
                    e.bookingReference(), e.amount(), e.reason(), e.refundInitiated());
            case PaymentFailed e -> String.format(
                    "Payment attempt #%d failed for booking #%s (amount=%s, txn=%s): %s",
                    e.attemptNumber(), e.aggregateId(), e.amount(), e.transactionReference(), e.failureReason());
        };
    }
}
