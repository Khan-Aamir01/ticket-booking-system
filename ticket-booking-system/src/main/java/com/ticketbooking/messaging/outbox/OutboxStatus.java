package com.ticketbooking.messaging.outbox;

/**
 * Dispatch lifecycle status for rows in {@code outbox_events}.
 */
public enum OutboxStatus {
    PENDING,
    PROCESSED,
    FAILED
}
