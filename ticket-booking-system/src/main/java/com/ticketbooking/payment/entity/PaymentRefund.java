package com.ticketbooking.payment.entity;

import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.common.audit.BaseEntity;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Refund/compensation ledger entity created when a captured payment cannot be fulfilled
 * (e.g. hold expiry, seat reassignment) or when a confirmed booking is cancelled.
 */
@Entity
@Table(
        name = "payment_refunds",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_payment_refunds_ref", columnNames = {"refund_reference"})
        },
        indexes = {
                @Index(name = "idx_payment_refunds_payment_id", columnList = "payment_id"),
                @Index(name = "idx_payment_refunds_booking_id", columnList = "booking_id"),
                @Index(name = "idx_payment_refunds_status", columnList = "status")
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentRefund extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "refund_reference", nullable = false, length = 100)
    private String refundReference;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id")
    private Booking booking;

    @Column(name = "gateway_refund_id", length = 100)
    private String gatewayRefundId;

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    @Builder.Default
    private String currency = "INR";

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private PaymentRefundStatus status = PaymentRefundStatus.PENDING;

    @Column(name = "gateway_provider", nullable = false, length = 50)
    private String gatewayProvider;

    @Lob
    @Column(name = "gateway_response")
    private String gatewayResponse;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PaymentRefund other)) return false;
        return id != null && Objects.equals(id, other.getId());
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
