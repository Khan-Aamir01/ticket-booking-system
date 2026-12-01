package com.ticketbooking.payment.gateway;

/**
 * Standardized outcome returned by a PaymentGateway invocation.
 */
public record PaymentGatewayResult(
        GatewayOutcome outcome,
        String gatewayTransactionId,
        String message,
        String failureReason,
        String rawResponse,
        long processingTimeMs,
        boolean duplicateCallbackSimulated
) {
    public enum GatewayOutcome {
        SUCCESS,
        FAILED,
        PENDING
    }
}
