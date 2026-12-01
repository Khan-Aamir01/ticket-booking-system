package com.ticketbooking.payment.entity;

/**
 * Supported customer payment methods aligned with Oracle chk_payments_method constraint.
 */
public enum PaymentMethod {
    CARD,
    UPI,
    NET_BANKING,
    WALLET
}
