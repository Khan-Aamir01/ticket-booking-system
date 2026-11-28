package com.ticketbooking.seat.dto;

import com.ticketbooking.seat.entity.SeatType;

/**
 * Clean data transfer object representing a physical seat.
 */
public record SeatResponse(
        Long id,
        Long screenId,
        String seatNumber,
        String seatRow,
        SeatType seatType
) {
}
