package com.ticketbooking.messaging.notification;

import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.BookingConfirmed;
import com.ticketbooking.messaging.event.DomainEvent;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.support.Acknowledgment;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Task 24: NotificationConsumer & Idempotent Processing Unit Tests")
class NotificationConsumerUnitTest {

    @Mock private ProcessedEventRepository processedEventRepository;
    @Mock private NotificationSender notificationSender;
    @Mock private Acknowledgment acknowledgment;

    private NotificationProcessingService processingService;
    private NotificationProperties notificationProperties;
    private NotificationConsumer notificationConsumer;

    @BeforeEach
    void setUp() {
        processingService = new NotificationProcessingService(processedEventRepository, notificationSender);
        notificationProperties = new NotificationProperties();
        notificationProperties.setGroupId("notification-consumer-group");
        notificationConsumer = new NotificationConsumer(processingService, notificationProperties);
    }

    @Test
    @DisplayName("1. Processes new event, persists processed_events, sends notification, and commits offset manually")
    void shouldProcessNewEventAndCommitManualOffset() {
        BookingConfirmed event = BookingConfirmed.of(
                101L, 10L, new BigDecimal("450.00"), "BKG-101", 5L, 20L, "TXN-101");
        when(processedEventRepository.existsByEventId(event.eventId().toString())).thenReturn(false);

        ConsumerRecord<String, DomainEvent> record =
                new ConsumerRecord<>(KafkaTopics.BOOKING_EVENTS, 1, 7L, event.aggregateId(), event);

        notificationConsumer.onDomainEvent(record, acknowledgment);

        verify(processedEventRepository).saveAndFlush(any(ProcessedEvent.class));
        verify(notificationSender, times(1)).sendNotification(event);
        verify(acknowledgment, times(1)).acknowledge();
    }

    @Test
    @DisplayName("2. Skips duplicate eventId cleanly and commits offset without re-sending notification")
    void shouldSkipDuplicateEventWithoutResendingNotification() {
        BookingConfirmed event = BookingConfirmed.of(
                102L, 10L, new BigDecimal("450.00"), "BKG-102", 5L, 21L, "TXN-102");
        when(processedEventRepository.existsByEventId(event.eventId().toString())).thenReturn(true);

        boolean processed = processingService.processEvent(
                event, "notification-consumer-group", KafkaTopics.BOOKING_EVENTS, 0, 12L);
        assertThat(processed).isFalse();

        ConsumerRecord<String, DomainEvent> record =
                new ConsumerRecord<>(KafkaTopics.BOOKING_EVENTS, 0, 12L, event.aggregateId(), event);
        notificationConsumer.onDomainEvent(record, acknowledgment);

        verify(processedEventRepository, never()).saveAndFlush(any());
        verify(notificationSender, never()).sendNotification(any());
        verify(acknowledgment, times(1)).acknowledge();
    }

    @Test
    @DisplayName("3. Concurrent unique constraint violation is handled as duplicate skip and commits offset")
    void shouldHandleConcurrentUniqueConstraintViolationGracefully() {
        BookingConfirmed event = BookingConfirmed.of(
                103L, 10L, new BigDecimal("300.00"), "BKG-103", 5L, 22L, "TXN-103");
        when(processedEventRepository.existsByEventId(event.eventId().toString())).thenReturn(false);
        when(processedEventRepository.saveAndFlush(any(ProcessedEvent.class)))
                .thenThrow(new DataIntegrityViolationException("ORA-00001: unique constraint UQ_PROCESSED_EVENTS_EVENT_ID violated"));

        ConsumerRecord<String, DomainEvent> record =
                new ConsumerRecord<>(KafkaTopics.BOOKING_EVENTS, 2, 3L, event.aggregateId(), event);

        notificationConsumer.onDomainEvent(record, acknowledgment);

        verify(notificationSender, never()).sendNotification(any());
        verify(acknowledgment, times(1)).acknowledge();
    }

    @Test
    @DisplayName("4. Propagates transient sender failure WITHOUT acknowledging offset so retry/DLT triggers")
    void shouldNotCommitOffsetWhenNotificationSenderFails() {
        BookingConfirmed event = BookingConfirmed.of(
                104L, 10L, new BigDecimal("500.00"), "BKG-104", 5L, 23L, "TXN-104");
        when(processedEventRepository.existsByEventId(event.eventId().toString())).thenReturn(false);
        doThrow(new RuntimeException("Simulated SMTP failure")).when(notificationSender).sendNotification(event);

        ConsumerRecord<String, DomainEvent> record =
                new ConsumerRecord<>(KafkaTopics.BOOKING_EVENTS, 0, 15L, event.aggregateId(), event);

        assertThatThrownBy(() -> notificationConsumer.onDomainEvent(record, acknowledgment))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Simulated SMTP failure");

        verify(acknowledgment, never()).acknowledge();
    }
}
