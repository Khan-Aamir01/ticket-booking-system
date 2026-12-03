package com.ticketbooking.reservation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request payload for creating a temporary seat reservation hold.
 */
public record CreateReservationRequest(
        @NotNull(message = "Show ID is required")
        @Positive(message = "Show ID must be positive")
        Long showId,

        @NotEmpty(message = "At least one show seat must be selected")
        @Size(max = 20, message = "Cannot reserve more than 20 seats in a single request")
        List<@NotNull(message = "Seat ID must not be null") @Positive(message = "Seat ID must be positive") Long> showSeatIds,

        @NotBlank(message = "Idempotency key is required")
        @Size(max = 100, message = "Idempotency key cannot exceed 100 characters")
        String idempotencyKey
) {
}
