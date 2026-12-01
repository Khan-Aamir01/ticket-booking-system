package com.ticketbooking.booking.dto;

import java.math.BigDecimal;

/**
 * Represents an individual seat reserved under a booking order.
 */
public record BookingSeatResponse(
        Long showSeatId,
        Long seatId,
        String seatNumber,
        String seatRow,
        String category,
        BigDecimal price
) {
}
