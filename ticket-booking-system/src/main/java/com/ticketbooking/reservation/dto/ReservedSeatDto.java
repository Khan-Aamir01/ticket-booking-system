package com.ticketbooking.reservation.dto;

import com.ticketbooking.seat.entity.SeatType;

import java.math.BigDecimal;

/**
 * Details of an individual seat reserved under a reservation hold.
 */
public record ReservedSeatDto(
        Long showSeatId,
        Long seatId,
        String seatNumber,
        String seatRow,
        SeatType category,
        BigDecimal price
) {
}
