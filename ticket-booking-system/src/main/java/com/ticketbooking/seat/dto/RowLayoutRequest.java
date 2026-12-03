package com.ticketbooking.seat.dto;

import com.ticketbooking.seat.entity.SeatType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Sub-request defining a specific row in a tiered auditorium layout.
 */
public record RowLayoutRequest(
        @NotBlank(message = "Row identifier is required")
        @Size(max = 10, message = "Row identifier must not exceed 10 characters")
        String row,

        @NotNull(message = "Seats per row count is required")
        @Min(value = 1, message = "Seats per row must be at least 1")
        @Max(value = 100, message = "Seats per row cannot exceed 100")
        Integer seatsPerRow,

        @NotNull(message = "Seat category is required")
        SeatType category
) {
}
