package com.ticketbooking.messaging.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Contract for all versioned domain events published over Apache Kafka.
 * Every event carries a unique {@code eventId} for downstream idempotency,
 * {@code aggregateId} used as the Kafka partition key for causal ordering,
 * {@code userId}, monetary {@code amount}, UTC {@code occurredAt}, and {@code schemaVersion}.
 */
public sealed interface DomainEvent permits
        ReservationCreated,
        ReservationExpired,
        BookingConfirmed,
        BookingCancelled,
        PaymentFailed {

    int CURRENT_SCHEMA_VERSION = 1;

    UUID eventId();

    String aggregateId();

    Long userId();

    BigDecimal amount();

    Instant occurredAt();

    int schemaVersion();

    default String eventType() {
        return getClass().getSimpleName();
    }
}
