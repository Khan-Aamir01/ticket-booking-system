package com.ticketbooking.payment.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Configuration properties for payment reconciliation background processing.
 */
@Data
@Component
@ConfigurationProperties(prefix = "payment.reconciliation")
public class PaymentReconciliationProperties {

    private boolean enabled = true;

    private long fixedDelayMs = 15000L;

    private Duration pendingTimeout = Duration.ofSeconds(30);

    private int batchSize = 100;
}
