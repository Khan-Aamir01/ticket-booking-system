package com.ticketbooking.messaging.notification;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for the idempotent Notification Kafka consumer,
 * exponential backoff retries, and dead-letter recovery.
 */
@Data
@Component
@ConfigurationProperties(prefix = "notification.consumer")
public class NotificationProperties {

    private String groupId = "notification-consumer-group";

    private Retry retry = new Retry();

    @Data
    public static class Retry {
        private long initialIntervalMs = 1000L;
        private double multiplier = 2.0;
        private long maxIntervalMs = 10000L;
        private int maxRetries = 2;
    }
}
