package com.ticketbooking.payment.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Webhook/callback payload delivered by the payment gateway (or simulator) to settle a payment attempt.
 */
public record PaymentCallbackRequest(
        @NotNull(message = "Callback payment status is required")
        CallbackStatus status,

        String transactionReference,

        String gatewayTransactionId,

        String failureReason,

        String rawPayload
) {
    public enum CallbackStatus {
        SUCCESS,
        FAILED
    }
}
