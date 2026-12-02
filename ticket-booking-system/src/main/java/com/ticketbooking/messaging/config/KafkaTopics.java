package com.ticketbooking.messaging.config;

import com.ticketbooking.messaging.event.*;

/**
 * Centralized Kafka topic names, partition counts, and routing rules.
 */
public final class KafkaTopics {

    public static final int DEFAULT_PARTITIONS = 3;
    public static final short DEFAULT_REPLICAS = 1;

    public static final String RESERVATION_EVENTS = "reservation-events";
    public static final String BOOKING_EVENTS = "booking-events";
    public static final String PAYMENT_EVENTS = "payment-events";

    public static final String DLT_SUFFIX = ".DLT";
    public static final String RESERVATION_EVENTS_DLT = RESERVATION_EVENTS + DLT_SUFFIX;
    public static final String BOOKING_EVENTS_DLT = BOOKING_EVENTS + DLT_SUFFIX;
    public static final String PAYMENT_EVENTS_DLT = PAYMENT_EVENTS + DLT_SUFFIX;

    private KafkaTopics() {
    }

    /**
     * Resolves the target topic for a given strongly-typed {@link DomainEvent}.
     */
    public static String resolveTopic(DomainEvent event) {
        return switch (event) {
            case ReservationCreated ignored -> RESERVATION_EVENTS;
            case ReservationExpired ignored -> RESERVATION_EVENTS;
            case BookingConfirmed ignored -> BOOKING_EVENTS;
            case BookingCancelled ignored -> BOOKING_EVENTS;
            case PaymentFailed ignored -> PAYMENT_EVENTS;
        };
    }
}
