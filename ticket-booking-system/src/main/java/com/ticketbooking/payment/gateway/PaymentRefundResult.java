package com.ticketbooking.payment.gateway;

/**
 * Outcome returned by {@link PaymentGateway#refundPayment}.
 */
public record PaymentRefundResult(
        boolean success,
        String gatewayRefundId,
        String failureReason,
        String rawResponse
) {
}
