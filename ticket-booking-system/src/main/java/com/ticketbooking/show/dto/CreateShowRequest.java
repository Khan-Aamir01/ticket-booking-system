package com.ticketbooking.show.dto;

import com.ticketbooking.seat.entity.SeatType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * Request payload for scheduling a movie screening in a theatre screen.
 */
public record CreateShowRequest(
        @NotNull(message = "Movie ID is required")
        Long movieId,

        @NotNull(message = "Screen ID is required")
        Long screenId,

        @NotNull(message = "Show start time is required")
        Instant startTime,

        Instant endTime,

        Integer turnaroundBufferMinutes,

        @NotNull(message = "Base ticket price is required")
        @DecimalMin(value = "0.0", inclusive = true, message = "Base price must not be negative")
        BigDecimal basePrice,

        Map<SeatType, BigDecimal> categoryPricing,

        String timeZone
) {
    public int getBufferMinutesOrDefault() {
        return (turnaroundBufferMinutes != null && turnaroundBufferMinutes >= 0) ? turnaroundBufferMinutes : 20;
    }
}
