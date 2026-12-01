package com.ticketbooking.booking.dto;

import com.ticketbooking.booking.entity.BookingStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Complete response DTO representing a customer's booking order.
 */
public record BookingResponse(
        Long id,
        String bookingReference,
        String idempotencyKey,
        Long userId,
        String userEmail,
        Long showId,
        String movieTitle,
        String theatreName,
        String screenName,
        Instant showTime,
        Long reservationId,
        BookingStatus status,
        BigDecimal totalAmount,
        Instant bookingTime,
        List<BookingSeatResponse> seats,
        Instant createdAt
) {
}
