package com.ticketbooking.messaging.notification;

import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.DomainEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Idempotent Kafka notification consumer across reservation, booking, and payment topics.
 * Uses manual immediate offset commits AFTER database idempotency persistence and
 * notification dispatch succeed.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationConsumer {

    private final NotificationProcessingService processingService;
    private final NotificationProperties notificationProperties;

    @KafkaListener(
            id = "notificationConsumerListener",
            topics = {
                    KafkaTopics.RESERVATION_EVENTS,
                    KafkaTopics.BOOKING_EVENTS,
                    KafkaTopics.PAYMENT_EVENTS
            },
            groupId = "${notification.consumer.group-id:notification-consumer-group}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void onDomainEvent(ConsumerRecord<String, DomainEvent> record, Acknowledgment acknowledgment) {
        DomainEvent event = record.value();
        if (event == null) {
            throw new IllegalArgumentException(String.format(
                    "Null DomainEvent payload at topic=%s partition=%d offset=%d",
                    record.topic(), record.partition(), record.offset()));
        }

        try {
            boolean processed = processingService.processEvent(
                    event,
                    notificationProperties.getGroupId(),
                    record.topic(),
                    record.partition(),
                    record.offset()
            );
            if (!processed) {
                log.debug("Duplicate eventId={} acknowledged without re-sending notification", event.eventId());
            }
        } catch (DataIntegrityViolationException duplicateRaceEx) {
            log.info("Concurrent duplicate detected by UNIQUE (event_id) for eventId={} (topic={}, partition={}, offset={}); skipping safely",
                    event.eventId(), record.topic(), record.partition(), record.offset());
        }

        // Manual offset commit ONLY after DB commit + notification dispatch (or confirmed duplicate skip)
        if (acknowledgment != null) {
            acknowledgment.acknowledge();
        }
    }
}
