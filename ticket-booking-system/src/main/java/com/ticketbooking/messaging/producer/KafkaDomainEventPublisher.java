package com.ticketbooking.messaging.producer;

import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.DomainEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;

/**
 * Publishes strongly-typed {@link DomainEvent} records to Kafka using {@code aggregateId}
 * (e.g., bookingId or reservationId) as the message key so events for the same aggregate
 * always land in the same partition and preserve causal ordering.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KafkaDomainEventPublisher {

    private final KafkaTemplate<String, DomainEvent> kafkaTemplate;

    public CompletableFuture<SendResult<String, DomainEvent>> publish(DomainEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("DomainEvent cannot be null");
        }
        String key = event.aggregateId();
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException(
                    "DomainEvent aggregateId cannot be null/blank; a deterministic message key is required for partition ordering");
        }

        String topic = KafkaTopics.resolveTopic(event);
        log.debug("Publishing {} (eventId={}) to topic='{}' with key='{}'",
                event.eventType(), event.eventId(), topic, key);

        return kafkaTemplate.send(topic, key, event)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Failed to publish {} (eventId={}, key={}) to topic '{}': {}",
                                event.eventType(), event.eventId(), key, topic, ex.getMessage(), ex);
                    } else if (result != null && result.getRecordMetadata() != null) {
                        var meta = result.getRecordMetadata();
                        log.info("Published {} (eventId={}, key={}) to topic={}, partition={}, offset={}",
                                event.eventType(), event.eventId(), key, meta.topic(), meta.partition(), meta.offset());
                    }
                });
    }
}
