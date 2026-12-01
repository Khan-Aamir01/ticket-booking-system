package com.ticketbooking.payment.gateway;

/**
 * Thrown when the external payment gateway call times out or its HTTP response is lost over the wire.
 * Leaves the persisted Payment attempt in PENDING state for subsequent webhook callback or reconciliation.
 */
public class PaymentGatewayTimeoutException extends RuntimeException {

    public PaymentGatewayTimeoutException(String message) {
        super(message);
    }

    public PaymentGatewayTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
