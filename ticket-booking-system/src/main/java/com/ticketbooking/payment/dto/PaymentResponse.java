package com.ticketbooking.payment.dto;

import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.entity.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Response DTO representing a Payment Attempt and its independent state transition history.
 */
public record PaymentResponse(
        Long id,
        String transactionReference,
        String idempotencyKey,
        Long bookingId,
        String bookingReference,
        String bookingStatus,
        Long reservationId,
        Long userId,
        Integer attemptNumber,
        BigDecimal amount,
        String currency,
        PaymentMethod paymentMethod,
        PaymentStatus status,
        String gatewayProvider,
        String gatewayTransactionId,
        String gatewayResponse,
        String failureReason,
        Instant callbackReceivedAt,
        boolean duplicateCallbackIgnored,
        List<PaymentEventResponse> events,
        Instant createdAt,
        Instant updatedAt
) {
}
