package com.ticketbooking.reservation.entity;

import com.ticketbooking.common.audit.BaseEntity;
import com.ticketbooking.common.state.StateTransitionEnforcer;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.user.entity.User;
import jakarta.persistence.CascadeType;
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
import jakarta.persistence.OneToMany;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Reservation entity representing a temporary checkout hold or booking cart.
 * Maps to the Oracle 'reservations' table.
 */
@Entity
@Table(
        name = "reservations",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_reservations_token", columnNames = {"reservation_token"}),
                @UniqueConstraint(name = "uq_reservations_user_idempotency", columnNames = {"user_id", "idempotency_key"})
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Reservation extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reservation_token", nullable = false, length = 64)
    private String reservationToken;

    @Column(name = "idempotency_key", nullable = false, length = 64)
    private String idempotencyKey;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "show_id", nullable = false)
    private Show show;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private ReservationStatus status = ReservationStatus.HELD;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Long version = 0L;

    @OneToMany(mappedBy = "reservation", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<ReservationSeat> reservationSeats = new ArrayList<>();

    // =========================================================================
    // Domain Lifecycle & Transition Methods
    // =========================================================================

    /**
     * Mutates the reservation status with strict state machine validation.
     * Enforced in one place via {@link StateTransitionEnforcer}.
     */
    public void transitionTo(ReservationStatus targetStatus) {
        StateTransitionEnforcer.validateReservationTransition(this.status, targetStatus, this.id);
        this.status = targetStatus;
    }

    public void confirm() {
        transitionTo(ReservationStatus.CONFIRMED);
    }

    public void expire() {
        transitionTo(ReservationStatus.EXPIRED);
    }

    public void cancel() {
        transitionTo(ReservationStatus.CANCELLED);
    }

    /**
     * Evaluates whether this reservation's hold has expired relative to a given point in time.
     */
    public boolean isExpired(Instant now) {
        if (this.status != ReservationStatus.HELD) {
            return false;
        }
        Instant referenceTime = (now != null) ? now : Instant.now();
        return this.expiresAt != null && this.expiresAt.isBefore(referenceTime);
    }

    public void addReservationSeat(ReservationSeat seat) {
        reservationSeats.add(seat);
        seat.setReservation(this);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Reservation other)) return false;
        return id != null && Objects.equals(id, other.getId());
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
