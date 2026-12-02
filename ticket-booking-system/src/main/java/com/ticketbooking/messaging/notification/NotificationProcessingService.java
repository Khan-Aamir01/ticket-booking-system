package com.ticketbooking.messaging.notification;

import com.ticketbooking.messaging.event.DomainEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Atomically records each processed {@code eventId} into {@code processed_events}
 * and dispatches the notification inside the same database transaction.
 * <p>
 * If {@link NotificationSender#sendNotification(DomainEvent)} throws, the DB transaction
 * rolls back the {@code processed_events} insert so Kafka retry/redelivery can re-attempt it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationProcessingService {

    private final ProcessedEventRepository processedEventRepository;
    private final NotificationSender notificationSender;

    /**
     * @return {@code true} if the event was newly processed, {@code false} if skipped as a duplicate
     */
    @Transactional
    public boolean processEvent(
            DomainEvent event,
            String consumerGroup,
            String topic,
            int partition,
            long offset
    ) {
        if (event == null || event.eventId() == null) {
            throw new IllegalArgumentException("DomainEvent and eventId must not be null");
        }

        String eventId = event.eventId().toString();
        if (processedEventRepository.existsByEventId(eventId)) {
            log.info("Skipping duplicate Kafka event {} (eventId={}, topic={}, partition={}, offset={})",
                    event.eventType(), eventId, topic, partition, offset);
            return false;
        }

        // Insert & flush before dispatching side effects so Oracle's UNIQUE (event_id)
        // constraint blocks concurrent duplicate consumers before a second notification is sent.
        ProcessedEvent record = ProcessedEvent.builder()
                .eventId(eventId)
                .consumerGroup(consumerGroup)
                .eventType(event.eventType())
                .aggregateId(event.aggregateId() != null ? event.aggregateId() : "unknown")
                .topic(topic)
                .partitionId(partition)
                .recordOffset(offset)
                .processedAt(Instant.now())
                .build();
        processedEventRepository.saveAndFlush(record);

        notificationSender.sendNotification(event);
        return true;
    }
}
