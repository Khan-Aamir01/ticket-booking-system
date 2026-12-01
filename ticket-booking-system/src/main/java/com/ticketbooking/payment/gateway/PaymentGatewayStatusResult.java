package com.ticketbooking.payment.gateway;

/**
 * Result returned by {@link PaymentGateway#queryPaymentStatus} during reconciliation.
 */
public record PaymentGatewayStatusResult(
        PaymentGatewayResult.GatewayOutcome outcome,
        String gatewayTransactionId,
        String failureReason,
        String rawResponse
) {
}
