package com.ticketbooking.messaging.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Domain event emitted when seats are atomically held under a new reservation.
 * Partition key: {@code aggregateId} (reservationId).
 */
public record ReservationCreated(
        UUID eventId,
        String aggregateId,
        Long userId,
        BigDecimal amount,
        Instant occurredAt,
        int schemaVersion,
        Long showId,
        List<Long> showSeatIds,
        Instant expiresAt
) implements DomainEvent {

    public static ReservationCreated of(
            Long reservationId,
            Long userId,
            BigDecimal amount,
            Long showId,
            List<Long> showSeatIds,
            Instant expiresAt
    ) {
        return new ReservationCreated(
                UUID.randomUUID(),
                String.valueOf(reservationId),
                userId,
                amount,
                Instant.now(),
                CURRENT_SCHEMA_VERSION,
                showId,
                showSeatIds != null ? List.copyOf(showSeatIds) : List.of(),
                expiresAt
        );
    }
}
