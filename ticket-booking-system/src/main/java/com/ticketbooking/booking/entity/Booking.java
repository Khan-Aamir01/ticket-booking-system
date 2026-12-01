package com.ticketbooking.booking.entity;

import com.ticketbooking.common.audit.BaseEntity;
import com.ticketbooking.common.state.StateTransitionEnforcer;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.user.entity.User;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Booking entity representing a customer's order for cinema show tickets.
 * Maps to the Oracle 'bookings' table.
 */
@Entity
@Table(
        name = "bookings",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_bookings_reference", columnNames = {"booking_reference"}),
                @UniqueConstraint(name = "uq_bookings_idempotency_key", columnNames = {"idempotency_key"}),
                @UniqueConstraint(name = "uq_bookings_reservation", columnNames = {"reservation_id"})
        },
        indexes = {
                @Index(name = "idx_bookings_user_id", columnList = "user_id"),
                @Index(name = "idx_bookings_show_id", columnList = "show_id"),
                @Index(name = "idx_bookings_status_time", columnList = "status, booking_time")
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Booking extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_reference", nullable = false, length = 64)
    private String bookingReference;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "show_id", nullable = false)
    private Show show;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_id", nullable = false)
    private Reservation reservation;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private BookingStatus status = BookingStatus.PENDING_PAYMENT;

    @Column(name = "booking_time", nullable = false)
    @Builder.Default
    private Instant bookingTime = Instant.now();

    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Long version = 0L;

    // =========================================================================
    // Domain Lifecycle & Transition Methods
    // =========================================================================

    /**
     * Single state-transition method that enforces allowed domain transitions in one place.
     * Enforced via {@link StateTransitionEnforcer}.
     * Rejects illegal transitions with {@link com.ticketbooking.common.exception.InvalidStateException}.
     */
    public void transitionTo(BookingStatus targetStatus) {
        StateTransitionEnforcer.validateBookingTransition(this.status, targetStatus, this.id);
        this.status = targetStatus;
    }

    public void confirm() {
        transitionTo(BookingStatus.CONFIRMED);
    }

    public void fail() {
        transitionTo(BookingStatus.FAILED);
    }

    public void expire() {
        transitionTo(BookingStatus.EXPIRED);
    }

    public void cancel() {
        transitionTo(BookingStatus.CANCELLED);
    }
}
