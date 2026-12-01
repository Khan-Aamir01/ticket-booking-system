package com.ticketbooking.payment.entity;

import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.common.audit.BaseEntity;
import com.ticketbooking.common.state.StateTransitionEnforcer;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.user.entity.User;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Payment Attempt entity representing a single financial attempt against an external payment gateway.
 * Each retry creates a distinct Payment row with its own unique idempotency_key and transaction_reference.
 * Stored independently from Booking state to allow multi-attempt retries, async webhooks, and reconciliation.
 */
@Entity
@Table(
        name = "payments",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_payments_txn_ref", columnNames = {"transaction_reference"}),
                @UniqueConstraint(name = "uq_payments_idempotency", columnNames = {"idempotency_key"})
        },
        indexes = {
                @Index(name = "idx_payments_reservation_id", columnList = "reservation_id"),
                @Index(name = "idx_payments_booking_id", columnList = "booking_id"),
                @Index(name = "idx_payments_status", columnList = "status"),
                @Index(name = "idx_payments_user_id", columnList = "user_id"),
                @Index(name = "idx_payments_booking_attempt", columnList = "booking_id, attempt_number")
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Payment extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_id", nullable = false)
    private Reservation reservation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id")
    private Booking booking;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "transaction_reference", nullable = false, length = 100)
    private String transactionReference;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    @Column(name = "attempt_number", nullable = false)
    @Builder.Default
    private Integer attemptNumber = 1;

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    @Builder.Default
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, length = 30)
    private PaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private PaymentStatus status = PaymentStatus.INITIATED;

    @Column(name = "gateway_provider", nullable = false, length = 50)
    private String gatewayProvider;

    @Column(name = "gateway_transaction_id", length = 100)
    private String gatewayTransactionId;

    @Lob
    @Column(name = "gateway_response")
    private String gatewayResponse;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "callback_received_at")
    private Instant callbackReceivedAt;

    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Long version = 0L;

    /**
     * Single enforced state-transition method for payment attempts.
     * Validates allowed transitions via {@link StateTransitionEnforcer}.
     */
    public PaymentStatus transitionTo(PaymentStatus targetStatus) {
        PaymentStatus previous = this.status;
        StateTransitionEnforcer.validatePaymentTransition(this.status, targetStatus, this.id);
        this.status = targetStatus;
        return previous;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Payment other)) return false;
        return id != null && Objects.equals(id, other.getId());
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
