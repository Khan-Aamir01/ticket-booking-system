package com.ticketbooking.messaging.notification;

import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.*;
import com.ticketbooking.messaging.producer.KafkaDomainEventPublisher;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

@Tag("integration")
@EmbeddedKafka(
        partitions = 3,
        topics = {
                KafkaTopics.RESERVATION_EVENTS,
                KafkaTopics.BOOKING_EVENTS,
                KafkaTopics.PAYMENT_EVENTS,
                KafkaTopics.RESERVATION_EVENTS_DLT,
                KafkaTopics.BOOKING_EVENTS_DLT,
                KafkaTopics.PAYMENT_EVENTS_DLT
        }
)
@TestPropertySource(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "outbox.publisher.enabled=false",
        "notification.consumer.retry.initial-interval-ms=50",
        "notification.consumer.retry.multiplier=2.0",
        "notification.consumer.retry.max-interval-ms=200",
        "notification.consumer.retry.max-retries=2"
})
@DisplayName("Task 24: Idempotent Notification Consumer, Backoff Retry & DLT Integration Tests")
class NotificationConsumerIntegrationTest extends AbstractIntegrationTest {

    @Autowired private KafkaDomainEventPublisher domainEventPublisher;
    @Autowired private KafkaTemplate<String, DomainEvent> kafkaTemplate;
    @Autowired private ProcessedEventRepository processedEventRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EmbeddedKafkaBroker embeddedKafkaBroker;
    @Autowired private KafkaListenerEndpointRegistry listenerEndpointRegistry;

    @SpyBean
    private NotificationSender notificationSender;

    private User customer;

    @BeforeEach
    void setUp() {
        reset(notificationSender);

        MessageListenerContainer container =
                listenerEndpointRegistry.getListenerContainer("notificationConsumerListener");
        assertThat(container).isNotNull();
        // 3 topics * 3 partitions = 9 topic-partitions
        ContainerTestUtils.waitForAssignment(container, 9);

        customer = userRepository.save(User.builder()
                .email("notify_" + UUID.randomUUID() + "@mail.com")
                .fullName("Notification User")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
    }

    @AfterEach
    void tearDown() {
        reset(notificationSender);
    }

    @Test
    @DisplayName("1. Consumes all 5 domain event types, logs simulated notifications, and records processed_events")
    void shouldConsumeAllFiveEventTypesAndRecordProcessedEvents() throws Exception {
        List<DomainEvent> events = List.of(
                ReservationCreated.of(1001L, customer.getId(), new BigDecimal("300.00"), 10L, List.of(1L), Instant.now().plusSeconds(300)),
                ReservationExpired.of(1002L, customer.getId(), new BigDecimal("300.00"), 10L, 1),
                BookingConfirmed.of(2001L, customer.getId(), new BigDecimal("600.00"), "BKG-2001", 10L, 1001L, "TXN-2001"),
                BookingCancelled.of(2002L, customer.getId(), new BigDecimal("600.00"), "BKG-2002", "Changed plan", true),
                PaymentFailed.of(2003L, customer.getId(), new BigDecimal("600.00"), 901L, "TXN-FAIL-1", 1, "Declined")
        );

        for (DomainEvent event : events) {
            domainEventPublisher.publish(event).get(10, TimeUnit.SECONDS);
        }

        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(processedEventRepository.count()).isEqualTo(5));

        for (DomainEvent event : events) {
            ProcessedEvent saved = processedEventRepository.findByEventId(event.eventId().toString()).orElseThrow();
            assertThat(saved.getEventType()).isEqualTo(event.eventType());
            assertThat(saved.getAggregateId()).isEqualTo(event.aggregateId());
            assertThat(saved.getConsumerGroup()).isEqualTo("notification-consumer-group");
            assertThat(saved.getProcessedAt()).isNotNull();
            verify(notificationSender, times(1)).sendNotification(
                    argThat(e -> e != null && e.eventId().equals(event.eventId())));
        }
    }

    @Test
    @DisplayName("2. Skips duplicate eventId cleanly and enforces UNIQUE (event_id) constraint in processed_events")
    void shouldDeduplicateRedeliveredEventAndEnforceUniqueConstraint() throws Exception {
        BookingConfirmed event = BookingConfirmed.of(
                3001L, customer.getId(), new BigDecimal("500.00"), "BKG-DEDUP-1", 11L, 110L, "TXN-DEDUP");

        // Publish the exact same event payload (same UUID eventId) twice
        kafkaTemplate.send(KafkaTopics.BOOKING_EVENTS, event.aggregateId(), event).get(10, TimeUnit.SECONDS);
        kafkaTemplate.send(KafkaTopics.BOOKING_EVENTS, event.aggregateId(), event).get(10, TimeUnit.SECONDS);

        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> {
                    assertThat(processedEventRepository.existsByEventId(event.eventId().toString())).isTrue();
                    verify(notificationSender, times(1)).sendNotification(
                            argThat(e -> e != null && e.eventId().equals(event.eventId())));
                });

        // Give any in-flight duplicate delivery a brief window to prove sender stays at 1 invocation
        Thread.sleep(400);
        assertThat(processedEventRepository.count()).isEqualTo(1);
        verify(notificationSender, times(1)).sendNotification(
                argThat(e -> e.eventId().equals(event.eventId())));

        // Verify Oracle UNIQUE constraint rejects duplicate event_id directly at DB layer
        ProcessedEvent duplicateRow = ProcessedEvent.builder()
                .eventId(event.eventId().toString())
                .consumerGroup("notification-consumer-group")
                .eventType("BookingConfirmed")
                .aggregateId(event.aggregateId())
                .build();
        assertThatThrownBy(() -> processedEventRepository.saveAndFlush(duplicateRow))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("3. Retries transient failure with backoff, rolls back failed insert, and commits once retry succeeds")
    void shouldRetryWithBackoffAndSucceedOnThirdAttempt() throws Exception {
        BookingConfirmed transientFailEvent = BookingConfirmed.of(
                4001L, customer.getId(), new BigDecimal("700.00"), "BKG-RETRY-1", 12L, 120L, "TXN-RETRY");

        AtomicInteger attempts = new AtomicInteger(0);
        doAnswer(invocation -> {
            int attempt = attempts.incrementAndGet();
            if (attempt <= 2) {
                throw new RuntimeException("Transient notification provider error #" + attempt);
            }
            return invocation.callRealMethod();
        }).when(notificationSender).sendNotification(argThat(e -> e != null && e.eventId().equals(transientFailEvent.eventId())));

        domainEventPublisher.publish(transientFailEvent).get(10, TimeUnit.SECONDS);

        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> {
                    assertThat(attempts.get()).isEqualTo(3);
                    assertThat(processedEventRepository.existsByEventId(transientFailEvent.eventId().toString())).isTrue();
                });

        // Confirm zero records landed in DLT since 3rd attempt recovered cleanly
        List<ConsumerRecord<String, byte[]>> dltRecords = pollDlt(
                KafkaTopics.BOOKING_EVENTS_DLT, "dlt-retry-check-" + UUID.randomUUID(), Duration.ofMillis(800));
        assertThat(dltRecords)
                .noneMatch(r -> transientFailEvent.aggregateId().equals(r.key()));
    }

    @Test
    @DisplayName("4. Sends permanently failing event to *.DLT after max retries and keeps partition unblocked")
    void shouldSendPoisonEventToDltAfterExhaustingRetries() throws Exception {
        BookingConfirmed failingEvent = BookingConfirmed.of(
                5001L, customer.getId(), new BigDecimal("800.00"), "BKG-FAIL-DLT", 13L, 130L, "TXN-POISON");
        BookingConfirmed healthyFollowUp = BookingConfirmed.of(
                5002L, customer.getId(), new BigDecimal("800.00"), "BKG-HEALTHY", 13L, 131L, "TXN-OK");

        doThrow(new RuntimeException("Permanent SMTP gateway error"))
                .when(notificationSender).sendNotification(argThat(e -> e != null && e.eventId().equals(failingEvent.eventId())));

        domainEventPublisher.publish(failingEvent).get(10, TimeUnit.SECONDS);

        String dltGroup = "dlt-failing-" + UUID.randomUUID();
        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> {
                    List<ConsumerRecord<String, byte[]>> dlt = pollDlt(
                            KafkaTopics.BOOKING_EVENTS_DLT, dltGroup, Duration.ofMillis(500));
                    assertThat(dlt).anySatisfy(rec -> {
                        assertThat(rec.key()).isEqualTo(failingEvent.aggregateId());
                        String payload = new String(rec.value(), StandardCharsets.UTF_8);
                        assertThat(payload).contains(failingEvent.eventId().toString());
                        Header origTopic = rec.headers().lastHeader("kafka_dlt-original-topic");
                        assertThat(origTopic).isNotNull();
                        assertThat(new String(origTopic.value(), StandardCharsets.UTF_8))
                                .isEqualTo(KafkaTopics.BOOKING_EVENTS);
                    });
                });

        // Failed event must NOT be committed to processed_events; retries = 1 initial + 2 retries = 3 attempts
        verify(notificationSender, times(3)).sendNotification(
                argThat(e -> e != null && e.eventId().equals(failingEvent.eventId())));
        assertThat(processedEventRepository.existsByEventId(failingEvent.eventId().toString())).isFalse();

        // Publish healthy follow-up event -> proves offset was committed after DLT recovery
        domainEventPublisher.publish(healthyFollowUp).get(10, TimeUnit.SECONDS);
        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() ->
                        assertThat(processedEventRepository.existsByEventId(healthyFollowUp.eventId().toString())).isTrue());
    }

    @Test
    @DisplayName("5. Routes deserialization failure directly to *.DLT with raw payload and commits offset")
    void shouldRouteDeserializationFailureDirectlyToDlt() throws Exception {
        String corruptPayload = "{not-valid-json-for-domain-event";
        String badKey = "corrupt-key-999";

        Map<String, Object> rawProducerProps = new HashMap<>(KafkaTestUtils.producerProps(embeddedKafkaBroker));
        rawProducerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        rawProducerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        KafkaTemplate<String, String> rawTemplate = new KafkaTemplate<>(
                new DefaultKafkaProducerFactory<>(rawProducerProps));

        rawTemplate.send(KafkaTopics.PAYMENT_EVENTS, badKey, corruptPayload).get(10, TimeUnit.SECONDS);

        String dltGroup = "dlt-deser-" + UUID.randomUUID();
        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> {
                    List<ConsumerRecord<String, byte[]>> dlt = pollDlt(
                            KafkaTopics.PAYMENT_EVENTS_DLT, dltGroup, Duration.ofMillis(500));
                    assertThat(dlt).anySatisfy(rec -> {
                        assertThat(rec.key()).isEqualTo(badKey);
                        assertThat(new String(rec.value(), StandardCharsets.UTF_8)).isEqualTo(corruptPayload);
                        assertThat(rec.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
                    });
                });

        assertThat(processedEventRepository.count()).isZero();

        // Healthy follow-up payment event still gets processed cleanly
        PaymentFailed validEvent = PaymentFailed.of(
                6001L, customer.getId(), new BigDecimal("400.00"), 777L, "TXN-6001", 1, "Insufficient funds");
        domainEventPublisher.publish(validEvent).get(10, TimeUnit.SECONDS);

        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() ->
                        assertThat(processedEventRepository.existsByEventId(validEvent.eventId().toString())).isTrue());
    }

    private List<ConsumerRecord<String, byte[]>> pollDlt(String dltTopic, String groupId, Duration maxWait) {
        Map<String, Object> props = KafkaTestUtils.consumerProps(groupId, "true", embeddedKafkaBroker);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (Consumer<String, byte[]> consumer = new DefaultKafkaConsumerFactory<>(
                props, new StringDeserializer(), new ByteArrayDeserializer()).createConsumer()) {
            consumer.subscribe(List.of(dltTopic));
            List<ConsumerRecord<String, byte[]>> collected = new ArrayList<>();
            long deadline = System.currentTimeMillis() + maxWait.toMillis();
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, byte[]> records = consumer.poll(Duration.ofMillis(100));
                records.forEach(collected::add);
                if (!collected.isEmpty()) {
                    break;
                }
            }
            return collected;
        }
    }
}
