package com.ticketbooking.payment.gateway;

/**
 * Thread-local holder carrying optional per-request simulation overrides for {@link MockPaymentGateway}.
 * Keeps controller and domain service signatures clean and free of mock parameters.
 */
public final class MockPaymentContextHolder {

    public record OverrideConfig(
            MockPaymentGateway.SimulationMode mode,
            Long delayMs,
            Boolean duplicateCallback,
            String failureReason
    ) {}

    private static final ThreadLocal<OverrideConfig> CONTEXT = new ThreadLocal<>();

    private MockPaymentContextHolder() {
    }

    public static void set(OverrideConfig config) {
        if (config == null) {
            CONTEXT.remove();
        } else {
            CONTEXT.set(config);
        }
    }

    public static OverrideConfig get() {
        return CONTEXT.get();
    }

    public static void clear() {
        CONTEXT.remove();
    }
}
