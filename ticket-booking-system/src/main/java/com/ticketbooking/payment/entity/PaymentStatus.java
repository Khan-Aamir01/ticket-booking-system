package com.ticketbooking.payment.entity;

import java.util.Set;

/**
 * State lifecycle enum for individual Payment Attempts.
 * Stored and transitioned independently of BookingStatus.
 *
 * Allowed State Transitions:
 * +-----------------+---------------------------------------+
 * | From            | Allowed Target States                 |
 * +-----------------+---------------------------------------+
 * | INITIATED       | PENDING, SUCCESS, FAILED, REFUND_REQ  |
 * | PENDING         | SUCCESS, FAILED, REFUND_REQUIRED      |
 * | SUCCESS         | REFUND_REQUIRED, REFUNDED             |
 * | REFUND_REQUIRED | REFUNDED                              |
 * | FAILED          | (Terminal - none)                     |
 * | REFUNDED        | (Terminal - none)                     |
 * +-----------------+---------------------------------------+
 */
public enum PaymentStatus {

    INITIATED {
        @Override
        public Set<PaymentStatus> allowedNextStates() {
            return Set.of(PENDING, SUCCESS, FAILED, REFUND_REQUIRED);
        }
    },

    PENDING {
        @Override
        public Set<PaymentStatus> allowedNextStates() {
            return Set.of(SUCCESS, FAILED, REFUND_REQUIRED);
        }
    },

    SUCCESS {
        @Override
        public Set<PaymentStatus> allowedNextStates() {
            return Set.of(REFUND_REQUIRED, REFUNDED);
        }
    },

    REFUND_REQUIRED {
        @Override
        public Set<PaymentStatus> allowedNextStates() {
            return Set.of(REFUNDED);
        }
    },

    FAILED {
        @Override
        public Set<PaymentStatus> allowedNextStates() {
            return Set.of();
        }
    },

    REFUNDED {
        @Override
        public Set<PaymentStatus> allowedNextStates() {
            return Set.of();
        }
    };

    public abstract Set<PaymentStatus> allowedNextStates();

    public boolean canTransitionTo(PaymentStatus target) {
        return target != null && allowedNextStates().contains(target);
    }

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == REFUNDED;
    }
}
