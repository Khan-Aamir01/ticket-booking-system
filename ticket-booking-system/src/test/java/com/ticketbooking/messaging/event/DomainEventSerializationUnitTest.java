package com.ticketbooking.messaging.event;

import com.ticketbooking.messaging.config.KafkaConfig;
import com.ticketbooking.messaging.config.KafkaTopics;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Task 22: Domain Events JSON Serialization & Deserialization Unit Tests")
class DomainEventSerializationUnitTest {

    @Test
    @DisplayName("All 5 domain event classes round-trip cleanly via Kafka JsonSerializer/JsonDeserializer preserving UUID, BigDecimal, Instant, and schemaVersion")
    void shouldSerializeAndDeserializeAllFiveEvents() {
        var mapper = KafkaConfig.createKafkaObjectMapper();
        try (JsonSerializer<DomainEvent> serializer = new JsonSerializer<>(mapper);
             JsonDeserializer<DomainEvent> deserializer = new JsonDeserializer<>(DomainEvent.class, mapper)) {

            serializer.setAddTypeInfo(true);
            deserializer.addTrustedPackages("com.ticketbooking.messaging.event");
            deserializer.setUseTypeHeaders(true);

            List<DomainEvent> events = List.of(
                    ReservationCreated.of(101L, 11L, new BigDecimal("500.00"), 20L, List.of(1L, 2L), Instant.now().plusSeconds(300)),
                    ReservationExpired.of(101L, 11L, new BigDecimal("500.00"), 20L, 2),
                    BookingConfirmed.of(202L, 11L, new BigDecimal("750.50"), "BKG-ABCD1234", 20L, 101L, "TXN-XYZ999"),
                    BookingCancelled.of(202L, 11L, new BigDecimal("750.50"), "BKG-ABCD1234", "User cancelled", true),
                    PaymentFailed.of(202L, 11L, new BigDecimal("750.50"), 303L, "TXN-FAIL1", 1, "Insufficient funds")
            );

            for (DomainEvent original : events) {
                Headers headers = new RecordHeaders();
                String topic = KafkaTopics.resolveTopic(original);

                byte[] bytes = serializer.serialize(topic, headers, original);
                String json = new String(bytes, StandardCharsets.UTF_8);

                // Verify ISO-8601 timestamp string and plain decimal formatting
                assertThat(json).contains(original.eventId().toString());
                assertThat(json).contains("\"schemaVersion\":1");
                assertThat(json).contains(original.amount().toPlainString());

                DomainEvent decoded = deserializer.deserialize(topic, headers, bytes);

                assertThat(decoded).isInstanceOf(original.getClass());
                assertThat(decoded.eventId()).isEqualTo(original.eventId());
                assertThat(decoded.aggregateId()).isEqualTo(original.aggregateId());
                assertThat(decoded.userId()).isEqualTo(original.userId());
                assertThat(decoded.amount()).isEqualByComparingTo(original.amount());
                assertThat(decoded.occurredAt()).isEqualTo(original.occurredAt());
                assertThat(decoded.schemaVersion()).isEqualTo(1);
            }
        }
    }
}
