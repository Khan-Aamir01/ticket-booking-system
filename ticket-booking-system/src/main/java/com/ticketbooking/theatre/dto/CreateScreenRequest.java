package com.ticketbooking.theatre.dto;

import com.ticketbooking.theatre.entity.ScreenType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request payload for creating a screen within a theatre.
 */
public record CreateScreenRequest(
        @NotBlank(message = "Screen name is required")
        @Size(max = 100, message = "Screen name must not exceed 100 characters")
        String name,

        @NotNull(message = "Total seats capacity is required")
        @Min(value = 1, message = "Total seats must be at least 1")
        Integer totalSeats,

        ScreenType screenType
) {
    public ScreenType getScreenTypeOrDefault() {
        return screenType != null ? screenType : ScreenType.STANDARD;
    }
}
