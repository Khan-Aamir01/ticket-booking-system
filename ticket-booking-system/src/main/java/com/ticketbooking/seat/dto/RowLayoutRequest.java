package com.ticketbooking.seat.dto;

import com.ticketbooking.seat.entity.SeatType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Sub-request defining a specific row in a tiered auditorium layout.
 */
public record RowLayoutRequest(
        @NotBlank(message = "Row identifier is required")
        String row,

        @NotNull(message = "Seats per row count is required")
        @Min(value = 1, message = "Seats per row must be at least 1")
        Integer seatsPerRow,

        @NotNull(message = "Seat category is required")
        SeatType category
) {
}
