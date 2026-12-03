package com.ticketbooking.booking.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Request payload to initiate a booking order from an active HELD reservation.
 */
public record CreateBookingRequest(
        @NotNull(message = "Reservation ID is required")
        @Positive(message = "Reservation ID must be positive")
        Long reservationId,

        @NotBlank(message = "Idempotency key is required")
        @Size(max = 100, message = "Idempotency key cannot exceed 100 characters")
        String idempotencyKey
) {
}
