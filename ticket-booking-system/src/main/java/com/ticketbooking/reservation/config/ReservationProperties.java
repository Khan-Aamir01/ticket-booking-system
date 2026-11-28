package com.ticketbooking.reservation.config;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Configuration properties for reservation hold lifetimes.
 * Configured via 'reservation.hold-duration' (default: 5 minutes).
 */
@Getter
@Setter
@Validated
@Component
@ConfigurationProperties(prefix = "reservation")
public class ReservationProperties {

    /**
     * Duration for which a temporary seat hold remains valid before expiring.
     * Default: 5 minutes.
     */
    @NotNull(message = "Reservation hold duration must not be null")
    private Duration holdDuration = Duration.ofMinutes(5);

    /**
     * Selected seat reservation concurrency strategy.
     * Supported values:
     * <ul>
     *   <li>CONDITIONAL_UPDATE (Variant C - default, atomic SQL UPDATE without explicit locks)</li>
     *   <li>PESSIMISTIC_WRITE (Variant B - SELECT ... FOR UPDATE with row locks)</li>
     *   <li>JVM_LOCK (Variant A - single-node in-memory ReentrantLock)</li>
     * </ul>
     */
    @NotNull(message = "Reservation strategy must not be null")
    private StrategyType strategy = StrategyType.CONDITIONAL_UPDATE;

    /**
     * Expiry service scheduling and batch processing properties.
     */
    private ExpiryProperties expiry = new ExpiryProperties();

    @Getter
    @Setter
    public static class ExpiryProperties {
        /**
         * Scheduled fixed delay in milliseconds (default: 10000 ms / 10s).
         */
        private long fixedDelayMs = 10_000L;

        /**
         * Maximum batch size of expired reservations to process per sweep (default: 200).
         */
        private int batchSize = 200;

        /**
         * Whether the expiry background job is enabled (default: true).
         */
        private boolean enabled = true;
    }

    public enum StrategyType {
        JVM_LOCK,
        PESSIMISTIC_WRITE,
        CONDITIONAL_UPDATE
    }
}
