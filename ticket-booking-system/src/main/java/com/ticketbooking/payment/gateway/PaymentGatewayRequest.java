package com.ticketbooking.payment.gateway;

import com.ticketbooking.payment.entity.PaymentMethod;

import java.math.BigDecimal;

/**
 * Provider-agnostic request payload sent to external payment gateways.
 */
public record PaymentGatewayRequest(
        Long paymentId,
        String transactionReference,
        Long bookingId,
        String bookingReference,
        BigDecimal amount,
        String currency,
        PaymentMethod paymentMethod,
        String idempotencyKey
) {
}
