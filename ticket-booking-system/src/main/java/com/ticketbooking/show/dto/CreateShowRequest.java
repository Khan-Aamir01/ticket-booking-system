package com.ticketbooking.show.dto;

import com.ticketbooking.seat.entity.SeatType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * Request payload for scheduling a movie screening in a theatre screen.
 */
public record CreateShowRequest(
        @NotNull(message = "Movie ID is required")
        @Positive(message = "Movie ID must be positive")
        Long movieId,

        @NotNull(message = "Screen ID is required")
        @Positive(message = "Screen ID must be positive")
        Long screenId,

        @NotNull(message = "Show start time is required")
        Instant startTime,

        Instant endTime,

        @Min(value = 0, message = "Turnaround buffer cannot be negative")
        @Max(value = 180, message = "Turnaround buffer cannot exceed 180 minutes")
        Integer turnaroundBufferMinutes,

        @NotNull(message = "Base ticket price is required")
        @DecimalMin(value = "0.0", inclusive = true, message = "Base price must not be negative")
        @DecimalMax(value = "100000.00", message = "Base price exceeds maximum allowed threshold")
        BigDecimal basePrice,

        Map<SeatType, @DecimalMin(value = "0.0", inclusive = true, message = "Category price must not be negative") BigDecimal> categoryPricing,

        @Size(max = 64, message = "Time zone must not exceed 64 characters")
        String timeZone
) {
    public int getBufferMinutesOrDefault() {
        return (turnaroundBufferMinutes != null && turnaroundBufferMinutes >= 0) ? turnaroundBufferMinutes : 20;
    }
}
