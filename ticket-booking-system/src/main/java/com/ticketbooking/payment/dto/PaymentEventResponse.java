package com.ticketbooking.payment.dto;

import java.time.Instant;

/**
 * DTO representing an individual payment lifecycle audit event.
 */
public record PaymentEventResponse(
        Long id,
        String eventType,
        String fromStatus,
        String toStatus,
        String payload,
        Instant createdAt,
        String createdBy
) {
}
