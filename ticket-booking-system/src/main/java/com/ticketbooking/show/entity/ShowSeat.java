package com.ticketbooking.show.entity;

import com.ticketbooking.common.audit.BaseEntity;
import com.ticketbooking.common.state.StateTransitionEnforcer;
import com.ticketbooking.seat.entity.Seat;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Show-specific seat inventory entity representing the availability, price, and locking state
 * of a physical seat for a particular show.
 * Maps to the Oracle 'show_seats' table.
 */
@Entity
@Table(
        name = "show_seats",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_show_seats_show_seat", columnNames = {"show_id", "seat_id"})
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ShowSeat extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "show_id", nullable = false)
    private Show show;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seat_id", nullable = false)
    private Seat seat;

    @Column(name = "price", nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private ShowSeatStatus status = ShowSeatStatus.AVAILABLE;

    @Column(name = "reservation_id")
    private Long reservationId;

    @Column(name = "hold_expires_at")
    private Instant holdExpiresAt;

    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Long version = 0L;

    // =========================================================================
    // Domain Lifecycle & Transition Methods
    // =========================================================================

    /**
     * Mutates the seat inventory status with centralized state machine validation.
     * Enforced in one place via {@link StateTransitionEnforcer}.
     */
    public void transitionTo(ShowSeatStatus targetStatus) {
        StateTransitionEnforcer.validateShowSeatTransition(this.status, targetStatus, this.id);
        this.status = targetStatus;
    }

    /**
     * Places a temporary checkout hold on this seat linked to a reservation.
     */
    public void hold(Long reservationId, Instant holdExpiresAt) {
        transitionTo(ShowSeatStatus.HELD);
        this.reservationId = reservationId;
        this.holdExpiresAt = holdExpiresAt;
    }

    /**
     * Releases this seat from an active or expired hold back to available inventory.
     */
    public void release() {
        transitionTo(ShowSeatStatus.AVAILABLE);
        this.reservationId = null;
        this.holdExpiresAt = null;
    }

    /**
     * Permanently marks this seat as booked upon successful payment confirmation.
     */
    public void book() {
        transitionTo(ShowSeatStatus.BOOKED);
        this.holdExpiresAt = null;
    }

    /**
     * Evaluates whether an active hold has passed its TTL expiration timestamp.
     */
    public boolean isHoldExpired(Instant now) {
        if (this.status != ShowSeatStatus.HELD && this.status != ShowSeatStatus.LOCKED) {
            return false;
        }
        Instant reference = (now != null) ? now : Instant.now();
        return this.holdExpiresAt != null && this.holdExpiresAt.isBefore(reference);
    }

    /**
     * Resolves the effective status, treating expired holds dynamically as AVAILABLE.
     */
    public ShowSeatStatus getEffectiveStatus(Instant now) {
        if (isHoldExpired(now)) {
            return ShowSeatStatus.AVAILABLE;
        }
        return this.status;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShowSeat other)) return false;
        return id != null && Objects.equals(id, other.getId());
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
