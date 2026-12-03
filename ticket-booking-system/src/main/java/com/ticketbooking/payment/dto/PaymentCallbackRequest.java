package com.ticketbooking.payment.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Webhook/callback payload delivered by the payment gateway (or simulator) to settle a payment attempt.
 */
public record PaymentCallbackRequest(
        @NotNull(message = "Callback payment status is required")
        CallbackStatus status,

        @Size(max = 100, message = "Transaction reference cannot exceed 100 characters")
        String transactionReference,

        @Size(max = 100, message = "Gateway transaction ID cannot exceed 100 characters")
        String gatewayTransactionId,

        @Size(max = 500, message = "Failure reason cannot exceed 500 characters")
        String failureReason,

        @Size(max = 4000, message = "Raw payload cannot exceed 4000 characters")
        String rawPayload
) {
    public enum CallbackStatus {
        SUCCESS,
        FAILED
    }
}
