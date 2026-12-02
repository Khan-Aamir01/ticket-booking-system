package com.ticketbooking.messaging.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.messaging.config.KafkaConfig;
import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Persists domain events into {@code outbox_events} within the caller's active database transaction
 * ({@link Propagation#MANDATORY}), guaranteeing atomicity between business state updates and event emission.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxService {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper kafkaObjectMapper = KafkaConfig.createKafkaObjectMapper();

    /**
     * Enqueues a {@link DomainEvent} into {@code outbox_events} with {@code published_at = NULL}
     * inside the currently active DB transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent enqueue(String aggregateType, DomainEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("DomainEvent cannot be null when writing to outbox");
        }
        String jsonPayload = serializeEvent(event);
        String topic = KafkaTopics.resolveTopic(event);

        OutboxEvent outboxEvent = OutboxEvent.builder()
                .aggregateType(aggregateType)
                .aggregateId(event.aggregateId())
                .eventType(event.eventType())
                .topic(topic)
                .payload(jsonPayload)
                .status(OutboxStatus.PENDING)
                .retryCount(0)
                .createdAt(Instant.now())
                .publishedAt(null)
                .build();

        OutboxEvent saved = outboxEventRepository.save(outboxEvent);
        log.debug("Enqueued outbox event {} (id={}, aggregateId={}, topic={}) inside active transaction",
                saved.getEventType(), saved.getId(), saved.getAggregateId(), saved.getTopic());
        return saved;
    }

    public String serializeEvent(DomainEvent event) {
        try {
            return kafkaObjectMapper.writeValueAsString(event);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize domain event " + event.eventType() + " for outbox", ex);
        }
    }

    public DomainEvent deserializeEvent(String eventType, String payload) {
        try {
            Class<? extends DomainEvent> targetClass = switch (eventType) {
                case "ReservationCreated" -> ReservationCreated.class;
                case "ReservationExpired" -> ReservationExpired.class;
                case "BookingConfirmed" -> BookingConfirmed.class;
                case "BookingCancelled" -> BookingCancelled.class;
                case "PaymentFailed" -> PaymentFailed.class;
                default -> throw new IllegalArgumentException("Unsupported outbox eventType: " + eventType);
            };
            return kafkaObjectMapper.readValue(payload, targetClass);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to deserialize outbox event type " + eventType, ex);
        }
    }
}
