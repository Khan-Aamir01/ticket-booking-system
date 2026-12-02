package com.ticketbooking.messaging.outbox;

import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.BookingConfirmed;
import com.ticketbooking.messaging.event.DomainEvent;
import com.ticketbooking.messaging.producer.KafkaDomainEventPublisher;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Task 23: OutboxPublisherService Unit Tests (ACK, Retry, Max-Retries)")
class OutboxPublisherUnitTest {

    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private KafkaDomainEventPublisher kafkaDomainEventPublisher;
    @Mock private PlatformTransactionManager transactionManager;

    private OutboxService outboxService;
    private OutboxProperties outboxProperties;
    private OutboxPublisherService outboxPublisherService;

    @BeforeEach
    void setUp() {
        outboxService = new OutboxService(outboxEventRepository);
        outboxProperties = new OutboxProperties();
        outboxProperties.setBatchSize(50);
        outboxProperties.setMaxRetries(3);
        outboxProperties.setSendTimeoutSeconds(5);

        outboxPublisherService = new OutboxPublisherService(
                outboxEventRepository,
                outboxService,
                kafkaDomainEventPublisher,
                outboxProperties,
                transactionManager
        );

        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @Test
    @DisplayName("1. Marks published_at and status=PROCESSED only after Kafka broker ACK completes")
    void shouldSetPublishedAtAfterKafkaAck() {
        BookingConfirmed event = BookingConfirmed.of(
                100L, 1L, new BigDecimal("500.00"), "BKG-100", 10L, 50L, "TXN-100");
        OutboxEvent row = OutboxEvent.builder()
                .id(1L)
                .aggregateType("BOOKING")
                .aggregateId(event.aggregateId())
                .eventType(event.eventType())
                .topic(KafkaTopics.BOOKING_EVENTS)
                .payload(outboxService.serializeEvent(event))
                .status(OutboxStatus.PENDING)
                .retryCount(0)
                .createdAt(Instant.now())
                .publishedAt(null)
                .build();

        when(outboxEventRepository.claimUnpublishedBatchSkipLocked(50)).thenReturn(List.of(row));

        RecordMetadata meta = new RecordMetadata(
                new TopicPartition(KafkaTopics.BOOKING_EVENTS, 1), 0L, 0, 0L, 0, 0);
        SendResult<String, DomainEvent> sendResult = new SendResult<>(
                new ProducerRecord<>(KafkaTopics.BOOKING_EVENTS, event.aggregateId(), event), meta);
        when(kafkaDomainEventPublisher.publish(any(DomainEvent.class)))
                .thenReturn(CompletableFuture.completedFuture(sendResult));

        int published = outboxPublisherService.publishPendingBatch();

        assertThat(published).isEqualTo(1);
        assertThat(row.getPublishedAt()).isNotNull();
        assertThat(row.getProcessedAt()).isNotNull();
        assertThat(row.getStatus()).isEqualTo(OutboxStatus.PROCESSED);
        assertThat(row.getErrorMessage()).isNull();
        verify(outboxEventRepository).saveAllAndFlush(List.of(row));
    }

    @Test
    @DisplayName("2. Leaves published_at NULL and increments retryCount when Kafka send fails")
    void shouldKeepPublishedAtNullWhenKafkaPublishFails() {
        BookingConfirmed event = BookingConfirmed.of(
                101L, 1L, new BigDecimal("500.00"), "BKG-101", 10L, 51L, "TXN-101");
        OutboxEvent row = OutboxEvent.builder()
                .id(2L)
                .aggregateType("BOOKING")
                .aggregateId(event.aggregateId())
                .eventType(event.eventType())
                .topic(KafkaTopics.BOOKING_EVENTS)
                .payload(outboxService.serializeEvent(event))
                .status(OutboxStatus.PENDING)
                .retryCount(0)
                .createdAt(Instant.now())
                .publishedAt(null)
                .build();

        when(outboxEventRepository.claimUnpublishedBatchSkipLocked(50)).thenReturn(List.of(row));

        CompletableFuture<SendResult<String, DomainEvent>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("Broker unavailable"));
        when(kafkaDomainEventPublisher.publish(any(DomainEvent.class))).thenReturn(failedFuture);

        int published = outboxPublisherService.publishPendingBatch();

        assertThat(published).isZero();
        assertThat(row.getPublishedAt()).isNull();
        assertThat(row.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(row.getRetryCount()).isEqualTo(1);
        assertThat(row.getErrorMessage()).contains("Broker unavailable");
    }

    @Test
    @DisplayName("3. Marks status=FAILED once maxRetries is exhausted while keeping published_at NULL")
    void shouldMarkFailedAfterMaxRetries() {
        BookingConfirmed event = BookingConfirmed.of(
                102L, 1L, new BigDecimal("500.00"), "BKG-102", 10L, 52L, "TXN-102");
        OutboxEvent row = OutboxEvent.builder()
                .id(3L)
                .aggregateType("BOOKING")
                .aggregateId(event.aggregateId())
                .eventType(event.eventType())
                .topic(KafkaTopics.BOOKING_EVENTS)
                .payload(outboxService.serializeEvent(event))
                .status(OutboxStatus.PENDING)
                .retryCount(2) // maxRetries = 3 -> next failure marks FAILED
                .createdAt(Instant.now())
                .publishedAt(null)
                .build();

        when(outboxEventRepository.claimUnpublishedBatchSkipLocked(50)).thenReturn(List.of(row));

        CompletableFuture<SendResult<String, DomainEvent>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("Kafka timeout"));
        when(kafkaDomainEventPublisher.publish(any(DomainEvent.class))).thenReturn(failedFuture);

        int published = outboxPublisherService.publishPendingBatch();

        assertThat(published).isZero();
        assertThat(row.getPublishedAt()).isNull();
        assertThat(row.getStatus()).isEqualTo(OutboxStatus.FAILED);
        assertThat(row.getRetryCount()).isEqualTo(3);
    }
}
