package com.ticketbooking.booking.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * Immutable append-only domain event entity for auditing all booking lifecycle transitions.
 * Maps to the Oracle 'booking_events' table.
 */
@Entity
@Table(
        name = "booking_events",
        indexes = {
                @Index(name = "idx_booking_events_booking_id", columnList = "booking_id"),
                @Index(name = "idx_booking_events_type_time", columnList = "event_type, created_at")
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BookingEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;

    @Column(name = "event_type", nullable = false, length = 50)
    private String eventType;

    @Lob
    @Column(name = "payload", nullable = false)
    private String payload;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    @Builder.Default
    private String createdBy = "SYSTEM";
}
