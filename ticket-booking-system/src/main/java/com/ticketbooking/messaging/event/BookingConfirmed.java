package com.ticketbooking.messaging.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain event emitted when payment settles and a booking transitions to CONFIRMED.
 * Partition key: {@code aggregateId} (bookingId) so all lifecycle events for a booking stay ordered.
 */
public record BookingConfirmed(
        UUID eventId,
        String aggregateId,
        Long userId,
        BigDecimal amount,
        Instant occurredAt,
        int schemaVersion,
        String bookingReference,
        Long showId,
        Long reservationId,
        String transactionReference
) implements DomainEvent {

    public static BookingConfirmed of(
            Long bookingId,
            Long userId,
            BigDecimal amount,
            String bookingReference,
            Long showId,
            Long reservationId,
            String transactionReference
    ) {
        return new BookingConfirmed(
                UUID.randomUUID(),
                String.valueOf(bookingId),
                userId,
                amount,
                Instant.now(),
                CURRENT_SCHEMA_VERSION,
                bookingReference,
                showId,
                reservationId,
                transactionReference
        );
    }
}
