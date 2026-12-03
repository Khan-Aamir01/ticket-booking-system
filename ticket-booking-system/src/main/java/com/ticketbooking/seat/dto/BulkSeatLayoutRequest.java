package com.ticketbooking.seat.dto;

import com.ticketbooking.seat.entity.SeatType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request payload for bulk creating physical seat layouts in an auditorium screen.
 * Supports both uniform grid creation (rows, seatsPerRow, category) and tiered multi-row layouts.
 */
public record BulkSeatLayoutRequest(
        // Mode 1: Uniform grid layout
        @Size(max = 100, message = "Rows count cannot exceed 100")
        List<@NotBlank(message = "Row label must not be blank") @Size(max = 10, message = "Row label must not exceed 10 characters") String> rows,

        @Min(value = 1, message = "Seats per row must be at least 1")
        @Max(value = 100, message = "Seats per row cannot exceed 100")
        Integer seatsPerRow,
        SeatType category,

        // Mode 2: Multi-tier row definitions
        @Valid
        @Size(max = 100, message = "Row layouts count cannot exceed 100")
        List<RowLayoutRequest> rowLayouts
) {
    public boolean isUniformGrid() {
        return rows != null && !rows.isEmpty() && seatsPerRow != null && category != null;
    }

    public boolean isTieredLayout() {
        return rowLayouts != null && !rowLayouts.isEmpty();
    }
}
