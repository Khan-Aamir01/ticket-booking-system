package com.ticketbooking.messaging.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain event emitted when a booking transitions to CANCELLED and seats are released.
 * Partition key: {@code aggregateId} (bookingId) so BookingCancelled always routes to the same partition as BookingConfirmed.
 */
public record BookingCancelled(
        UUID eventId,
        String aggregateId,
        Long userId,
        BigDecimal amount,
        Instant occurredAt,
        int schemaVersion,
        String bookingReference,
        String reason,
        boolean refundInitiated
) implements DomainEvent {

    public static BookingCancelled of(
            Long bookingId,
            Long userId,
            BigDecimal amount,
            String bookingReference,
            String reason,
            boolean refundInitiated
    ) {
        return new BookingCancelled(
                UUID.randomUUID(),
                String.valueOf(bookingId),
                userId,
                amount,
                Instant.now(),
                CURRENT_SCHEMA_VERSION,
                bookingReference,
                reason,
                refundInitiated
        );
    }
}
