package com.ticketbooking.reservation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Request payload for creating a temporary seat reservation hold.
 */
public record CreateReservationRequest(
        @NotNull(message = "Show ID is required")
        Long showId,

        @NotEmpty(message = "At least one show seat must be selected")
        List<Long> showSeatIds,

        @NotBlank(message = "Idempotency key is required")
        String idempotencyKey
) {
}
