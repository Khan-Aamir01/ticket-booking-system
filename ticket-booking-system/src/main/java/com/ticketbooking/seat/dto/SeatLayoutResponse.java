package com.ticketbooking.seat.dto;

import java.util.List;

/**
 * Clean data transfer object representing the full physical layout of a screen.
 */
public record SeatLayoutResponse(
        Long screenId,
        String screenName,
        Long theatreId,
        String theatreName,
        Integer totalCapacity,
        int generatedSeatCount,
        List<SeatResponse> seats
) {
}
