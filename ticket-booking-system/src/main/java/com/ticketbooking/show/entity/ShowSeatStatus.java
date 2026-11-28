package com.ticketbooking.show.entity;

import java.util.Set;

/**
 * State lifecycle of an individual seat within a specific scheduled show.
 *
 * Allowed State Transitions:
 * +-----------+-----------------------------------+
 * | From      | Allowed Target States             |
 * +-----------+-----------------------------------+
 * | AVAILABLE | HELD, BOOKED                      |
 * | HELD      | AVAILABLE, BOOKED, HELD           |
 * | LOCKED    | AVAILABLE, BOOKED (Legacy alias)  |
 * | BOOKED    | (Terminal - none)                 |
 * +-----------+-----------------------------------+
 */
public enum ShowSeatStatus {
    AVAILABLE {
        @Override
        public Set<ShowSeatStatus> allowedNextStates() {
            return Set.of(HELD, BOOKED);
        }
    },
    HELD {
        @Override
        public Set<ShowSeatStatus> allowedNextStates() {
            // Allows re-holding an expired hold, releasing back to AVAILABLE, or booking on payment confirmation
            return Set.of(AVAILABLE, BOOKED, HELD);
        }
    },
    LOCKED {
        @Override
        public Set<ShowSeatStatus> allowedNextStates() {
            return Set.of(AVAILABLE, BOOKED);
        }
    },
    BOOKED {
        @Override
        public Set<ShowSeatStatus> allowedNextStates() {
            return Set.of();
        }
    };

    /**
     * Returns the set of valid states this status is allowed to transition to.
     */
    public abstract Set<ShowSeatStatus> allowedNextStates();

    /**
     * Checks if a transition to the target status is permitted.
     */
    public boolean canTransitionTo(ShowSeatStatus target) {
        return target != null && allowedNextStates().contains(target);
    }
}
