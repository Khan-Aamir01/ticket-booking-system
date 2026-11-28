package com.ticketbooking.reservation.dto;

import com.ticketbooking.reservation.entity.ReservationStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Response payload returned upon successful creation or retrieval of a reservation.
 */
public record ReservationResponse(
        Long id,
        String reservationToken,
        String idempotencyKey,
        Long userId,
        String userEmail,
        Long showId,
        String movieTitle,
        String theatreName,
        String screenName,
        ReservationStatus status,
        BigDecimal totalAmount,
        Instant expiresAt,
        List<ReservedSeatDto> seats,
        Instant createdAt
) {
    /**
     * Alias returning reservationId as requested by API specification.
     */
    public Long reservationId() {
        return id;
    }

    /**
     * Helper returning list of show seat IDs reserved in this cart.
     */
    public List<Long> seatIds() {
        return (seats != null) ? seats.stream().map(ReservedSeatDto::showSeatId).toList() : List.of();
    }
}
