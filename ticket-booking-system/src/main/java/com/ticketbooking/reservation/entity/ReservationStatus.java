package com.ticketbooking.reservation.entity;

import java.util.Set;

/**
 * State lifecycle enum for temporary checkout holds and reservations.
 *
 * Allowed State Transitions:
 * +-----------+-----------------------------------+
 * | From      | Allowed Target States             |
 * +-----------+-----------------------------------+
 * | HELD      | CONFIRMED, EXPIRED, CANCELLED     |
 * | CONFIRMED | (Terminal - none)                 |
 * | EXPIRED   | (Terminal - none)                 |
 * | CANCELLED | (Terminal - none)                 |
 * +-----------+-----------------------------------+
 */
public enum ReservationStatus {
    HELD {
        @Override
        public Set<ReservationStatus> allowedNextStates() {
            return Set.of(CONFIRMED, EXPIRED, CANCELLED);
        }
    },
    CONFIRMED {
        @Override
        public Set<ReservationStatus> allowedNextStates() {
            return Set.of();
        }
    },
    EXPIRED {
        @Override
        public Set<ReservationStatus> allowedNextStates() {
            return Set.of();
        }
    },
    CANCELLED {
        @Override
        public Set<ReservationStatus> allowedNextStates() {
            return Set.of();
        }
    };

    /**
     * Returns the set of valid states this status is allowed to transition to.
     */
    public abstract Set<ReservationStatus> allowedNextStates();

    /**
     * Checks if a transition to the target status is permitted.
     */
    public boolean canTransitionTo(ReservationStatus target) {
        return target != null && allowedNextStates().contains(target);
    }
}
