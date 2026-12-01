package com.ticketbooking.payment.gateway;

/**
 * Abstraction over external payment service providers (Stripe, Razorpay, Mock, etc.).
 * Implementations perform remote I/O and MUST NEVER be invoked inside an active database transaction.
 */
public interface PaymentGateway {

    /**
     * Identifies the gateway provider name (e.g. "MOCK_GATEWAY").
     */
    String getProviderName();

    /**
     * Executes a payment charge or authorization request against the external gateway.
     *
     * @param request sanitized payment attempt parameters
     * @return gateway outcome (SUCCESS, FAILED, or PENDING)
     * @throws PaymentGatewayTimeoutException when the gateway response is lost or times out over the network
     */
    PaymentGatewayResult initiatePayment(PaymentGatewayRequest request);

    /**
     * Queries the gateway for the authoritative status of a payment whose response was lost or is stuck in PENDING.
     */
    PaymentGatewayStatusResult queryPaymentStatus(String transactionReference, String gatewayTransactionId);

    /**
     * Executes a refund / compensation credit against the external gateway.
     */
    PaymentRefundResult refundPayment(PaymentRefundRequest request);
}
