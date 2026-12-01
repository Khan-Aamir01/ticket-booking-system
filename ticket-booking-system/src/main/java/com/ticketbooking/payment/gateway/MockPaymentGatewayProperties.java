package com.ticketbooking.payment.gateway;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Externalized configuration properties for {@link MockPaymentGateway}.
 */
@Data
@Component
@ConfigurationProperties(prefix = "payment.mock")
public class MockPaymentGatewayProperties {

    /**
     * Default simulation mode: SUCCESS, FAILURE, PENDING, LOST_RESPONSE.
     */
    private MockPaymentGateway.SimulationMode mode = MockPaymentGateway.SimulationMode.SUCCESS;

    /**
     * Artificial processing latency in milliseconds to simulate slow gateway network calls.
     */
    private long delayMs = 0L;

    /**
     * Simulated failure reason when mode is FAILURE.
     */
    private String failureReason = "Mock gateway declined payment (insufficient funds)";

    /**
     * When true, simulates duplicate webhook callback delivery for testing idempotent callback handling.
     */
    private boolean duplicateCallback = false;

    /**
     * Delay in milliseconds before dispatching simulated async duplicate callbacks.
     */
    private long callbackDelayMs = 50L;
}
