package com.ticketbooking.messaging.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain event emitted when a held reservation expires and its seats return to AVAILABLE.
 * Partition key: {@code aggregateId} (reservationId).
 */
public record ReservationExpired(
        UUID eventId,
        String aggregateId,
        Long userId,
        BigDecimal amount,
        Instant occurredAt,
        int schemaVersion,
        Long showId,
        int releasedSeatCount
) implements DomainEvent {

    public static ReservationExpired of(
            Long reservationId,
            Long userId,
            BigDecimal amount,
            Long showId,
            int releasedSeatCount
    ) {
        return new ReservationExpired(
                UUID.randomUUID(),
                String.valueOf(reservationId),
                userId,
                amount,
                Instant.now(),
                CURRENT_SCHEMA_VERSION,
                showId,
                releasedSeatCount
        );
    }
}
