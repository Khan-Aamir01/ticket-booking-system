package com.ticketbooking.booking.entity;

import java.util.Set;

/**
 * State lifecycle enum for Customer Bookings.
 *
 * Allowed State Transitions:
 * +-----------------+----------------------------------------+
 * | From            | Allowed Target States                  |
 * +-----------------+----------------------------------------+
 * | PENDING_PAYMENT | CONFIRMED, FAILED, EXPIRED, CANCELLED  |
 * | CONFIRMED       | CANCELLED                              |
 * | FAILED          | (Terminal - none)                      |
 * | EXPIRED         | (Terminal - none)                      |
 * | CANCELLED       | (Terminal - none)                      |
 * +-----------------+----------------------------------------+
 */
public enum BookingStatus {

    PENDING_PAYMENT {
        @Override
        public Set<BookingStatus> allowedNextStates() {
            return Set.of(CONFIRMED, FAILED, EXPIRED, CANCELLED);
        }
    },

    CONFIRMED {
        @Override
        public Set<BookingStatus> allowedNextStates() {
            return Set.of(CANCELLED);
        }
    },

    FAILED {
        @Override
        public Set<BookingStatus> allowedNextStates() {
            return Set.of();
        }
    },

    EXPIRED {
        @Override
        public Set<BookingStatus> allowedNextStates() {
            return Set.of();
        }
    },

    CANCELLED {
        @Override
        public Set<BookingStatus> allowedNextStates() {
            return Set.of();
        }
    };

    /**
     * Returns the set of valid states this status is allowed to transition to.
     */
    public abstract Set<BookingStatus> allowedNextStates();

    /**
     * Checks if a transition to the target status is permitted.
     */
    public boolean canTransitionTo(BookingStatus target) {
        return allowedNextStates().contains(target);
    }
}
