package com.ticketbooking.payment.gateway;

import java.math.BigDecimal;

/**
 * Request payload sent to external payment gateway to issue a compensation or cancellation refund.
 */
public record PaymentRefundRequest(
        String refundReference,
        String originalTransactionReference,
        String gatewayTransactionId,
        BigDecimal amount,
        String currency,
        String reason
) {
}
