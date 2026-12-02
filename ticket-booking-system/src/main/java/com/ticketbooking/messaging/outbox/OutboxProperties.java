package com.ticketbooking.messaging.outbox;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for the transactional outbox background publisher.
 */
@Data
@Component
@ConfigurationProperties(prefix = "outbox.publisher")
public class OutboxProperties {

    private boolean enabled = true;

    private long fixedDelayMs = 2000L;

    private int batchSize = 50;

    private int maxRetries = 5;

    private long sendTimeoutSeconds = 5L;
}
