package com.ticketbooking.seat.dto;

import com.ticketbooking.seat.entity.SeatType;
import jakarta.validation.Valid;

import java.util.List;

/**
 * Request payload for bulk creating physical seat layouts in an auditorium screen.
 * Supports both uniform grid creation (rows, seatsPerRow, category) and tiered multi-row layouts.
 */
public record BulkSeatLayoutRequest(
        // Mode 1: Uniform grid layout
        List<String> rows,
        Integer seatsPerRow,
        SeatType category,

        // Mode 2: Multi-tier row definitions
        @Valid
        List<RowLayoutRequest> rowLayouts
) {
    public boolean isUniformGrid() {
        return rows != null && !rows.isEmpty() && seatsPerRow != null && category != null;
    }

    public boolean isTieredLayout() {
        return rowLayouts != null && !rowLayouts.isEmpty();
    }
}
