package com.ticketbooking.messaging.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.util.Map;

/**
 * Serializer for Dead-Letter Topic ({@code *.DLT}) publishing.
 * Preserves raw {@code byte[]} payloads when {@code ErrorHandlingDeserializer} catches
 * poison/malformed messages, and serializes {@code DomainEvent} or arbitrary POJOs as JSON.
 */
public class DltValueSerializer implements Serializer<Object> {

    private final ByteArraySerializer byteArraySerializer = new ByteArraySerializer();
    private final StringSerializer stringSerializer = new StringSerializer();
    private final JsonSerializer<Object> jsonSerializer;

    public DltValueSerializer(ObjectMapper objectMapper) {
        this.jsonSerializer = new JsonSerializer<>(objectMapper);
        this.jsonSerializer.setAddTypeInfo(true);
    }

    @Override
    public void configure(Map<String, ?> configs, boolean isKey) {
        byteArraySerializer.configure(configs, isKey);
        stringSerializer.configure(configs, isKey);
        jsonSerializer.configure(configs, isKey);
    }

    @Override
    public byte[] serialize(String topic, Object data) {
        return serialize(topic, null, data);
    }

    @Override
    public byte[] serialize(String topic, Headers headers, Object data) {
        if (data == null) {
            return null;
        }
        if (data instanceof byte[] rawBytes) {
            return byteArraySerializer.serialize(topic, headers, rawBytes);
        }
        if (data instanceof String str) {
            return stringSerializer.serialize(topic, headers, str);
        }
        return jsonSerializer.serialize(topic, headers, data);
    }

    @Override
    public void close() {
        byteArraySerializer.close();
        stringSerializer.close();
        jsonSerializer.close();
    }
}
