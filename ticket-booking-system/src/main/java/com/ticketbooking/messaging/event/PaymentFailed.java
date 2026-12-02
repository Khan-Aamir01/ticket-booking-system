package com.ticketbooking.messaging.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain event emitted when a payment attempt fails at the gateway or during callback processing.
 * Partition key: {@code aggregateId} (bookingId) so all payment failure/retry attempts for a booking share a partition.
 */
public record PaymentFailed(
        UUID eventId,
        String aggregateId,
        Long userId,
        BigDecimal amount,
        Instant occurredAt,
        int schemaVersion,
        Long paymentId,
        String transactionReference,
        Integer attemptNumber,
        String failureReason
) implements DomainEvent {

    public static PaymentFailed of(
            Long bookingId,
            Long userId,
            BigDecimal amount,
            Long paymentId,
            String transactionReference,
            Integer attemptNumber,
            String failureReason
    ) {
        return new PaymentFailed(
                UUID.randomUUID(),
                String.valueOf(bookingId),
                userId,
                amount,
                Instant.now(),
                CURRENT_SCHEMA_VERSION,
                paymentId,
                transactionReference,
                attemptNumber,
                failureReason
        );
    }
}
