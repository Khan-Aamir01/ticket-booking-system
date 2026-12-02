package com.ticketbooking.messaging;

import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.messaging.config.KafkaConfig;
import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.*;
import com.ticketbooking.messaging.producer.KafkaDomainEventPublisher;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.support.SendResult;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@EmbeddedKafka(
        partitions = 3,
        topics = {
                KafkaTopics.RESERVATION_EVENTS,
                KafkaTopics.BOOKING_EVENTS,
                KafkaTopics.PAYMENT_EVENTS
        }
)
@TestPropertySource(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.admin.auto-create=true"
})
@DisplayName("Task 22: Kafka KRaft/Topic Configuration, Key Partitioning & JSON Round-Trip Tests")
class KafkaInfrastructureIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private KafkaDomainEventPublisher publisher;

    @Autowired
    private EmbeddedKafkaBroker embeddedKafkaBroker;

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    @Test
    @DisplayName("1. All 3 topics exist with 3 partitions each")
    void shouldHaveThreePartitionsPerTopic() throws Exception {
        Map<String, Object> adminProps = Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers
        );
        try (AdminClient admin = AdminClient.create(adminProps)) {
            Map<String, TopicDescription> descriptions = admin.describeTopics(List.of(
                    KafkaTopics.RESERVATION_EVENTS,
                    KafkaTopics.BOOKING_EVENTS,
                    KafkaTopics.PAYMENT_EVENTS
            )).allTopicNames().get(10, TimeUnit.SECONDS);

            assertThat(descriptions.get(KafkaTopics.RESERVATION_EVENTS).partitions()).hasSize(3);
            assertThat(descriptions.get(KafkaTopics.BOOKING_EVENTS).partitions()).hasSize(3);
            assertThat(descriptions.get(KafkaTopics.PAYMENT_EVENTS).partitions()).hasSize(3);
        }
    }

    @Test
    @DisplayName("2. Publishes all 5 event types with aggregateId key, preserving per-booking partition ordering and distributing keys across 3 partitions")
    void shouldRouteSameBookingIdToSamePartitionAndDeserializeAllEvents() throws Exception {
        // 1. Verify same bookingId ("1001") routes BookingConfirmed & BookingCancelled to the EXACT same partition in order
        BookingConfirmed confirmed = BookingConfirmed.of(
                1001L, 42L, new BigDecimal("600.00"), "BKG-ORD-01", 10L, 500L, "TXN-1001");
        BookingCancelled cancelled = BookingCancelled.of(
                1001L, 42L, new BigDecimal("600.00"), "BKG-ORD-01", "User requested cancel", true);

        SendResult<String, DomainEvent> r1 = publisher.publish(confirmed).get(10, TimeUnit.SECONDS);
        SendResult<String, DomainEvent> r2 = publisher.publish(cancelled).get(10, TimeUnit.SECONDS);

        assertThat(r1.getRecordMetadata().partition()).isEqualTo(r2.getRecordMetadata().partition());
        assertThat(r2.getRecordMetadata().offset()).isGreaterThan(r1.getRecordMetadata().offset());

        // 2. Publish ReservationCreated, ReservationExpired, and PaymentFailed
        ReservationCreated resCreated = ReservationCreated.of(
                500L, 42L, new BigDecimal("600.00"), 10L, List.of(1L, 2L), Instant.now().plusSeconds(300));
        ReservationExpired resExpired = ReservationExpired.of(
                501L, 43L, new BigDecimal("300.00"), 10L, 1);
        PaymentFailed payFailed = PaymentFailed.of(
                1001L, 42L, new BigDecimal("600.00"), 77L, "TXN-FAIL-77", 1, "Insufficient funds");

        publisher.publish(resCreated).get(10, TimeUnit.SECONDS);
        publisher.publish(resExpired).get(10, TimeUnit.SECONDS);
        publisher.publish(payFailed).get(10, TimeUnit.SECONDS);

        // 3. Publish multiple distinct bookingIds to verify distribution across all 3 partitions
        Set<Integer> seenPartitions = new HashSet<>();
        for (long bookingId = 1; bookingId <= 20; bookingId++) {
            var ev = BookingConfirmed.of(
                    bookingId, 42L, new BigDecimal("250.00"), "BKG-" + bookingId, 10L, bookingId, "TXN-" + bookingId);
            int p = publisher.publish(ev).get(10, TimeUnit.SECONDS).getRecordMetadata().partition();
            seenPartitions.add(p);
        }
        assertThat(seenPartitions).containsExactlyInAnyOrder(0, 1, 2);

        // 4. Consume and verify deserialized records & message keys
        Map<String, Object> consumerProps = KafkaTestUtils.consumerProps(
                "task22-verify-group-" + UUID.randomUUID(), "false", embeddedKafkaBroker);
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        JsonDeserializer<DomainEvent> valueDeserializer =
                new JsonDeserializer<>(DomainEvent.class, KafkaConfig.createKafkaObjectMapper());
        valueDeserializer.addTrustedPackages("com.ticketbooking.messaging.event");
        valueDeserializer.setUseTypeHeaders(true);

        try (Consumer<String, DomainEvent> consumer = new DefaultKafkaConsumerFactory<>(
                consumerProps, new StringDeserializer(), valueDeserializer).createConsumer()) {
            consumer.subscribe(List.of(
                    KafkaTopics.RESERVATION_EVENTS,
                    KafkaTopics.BOOKING_EVENTS,
                    KafkaTopics.PAYMENT_EVENTS
            ));

            List<ConsumerRecord<String, DomainEvent>> collected = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 10_000L;
            while (collected.size() < 25 && System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, DomainEvent> polled = consumer.poll(Duration.ofMillis(250));
                polled.forEach(collected::add);
            }

            assertThat(collected).hasSizeGreaterThanOrEqualTo(25);
            assertThat(collected).anySatisfy(rec -> {
                assertThat(rec.key()).isEqualTo("1001");
                assertThat(rec.value()).isInstanceOf(BookingConfirmed.class);
                assertThat(rec.value().eventId()).isEqualTo(confirmed.eventId());
            });
            assertThat(collected).anySatisfy(rec -> {
                assertThat(rec.key()).isEqualTo("1001");
                assertThat(rec.value()).isInstanceOf(BookingCancelled.class);
                assertThat(rec.value().eventId()).isEqualTo(cancelled.eventId());
            });
            assertThat(collected).anySatisfy(rec -> {
                assertThat(rec.key()).isEqualTo("1001");
                assertThat(rec.value()).isInstanceOf(PaymentFailed.class);
            });
            assertThat(collected).anySatisfy(rec -> {
                assertThat(rec.key()).isEqualTo("500");
                assertThat(rec.value()).isInstanceOf(ReservationCreated.class);
            });
            assertThat(collected).anySatisfy(rec -> {
                assertThat(rec.key()).isEqualTo("501");
                assertThat(rec.value()).isInstanceOf(ReservationExpired.class);
            });
        }
    }
}
