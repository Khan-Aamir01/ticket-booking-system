package com.ticketbooking.booking.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Request payload to initiate a booking order from an active HELD reservation.
 */
public record CreateBookingRequest(
        @NotNull(message = "Reservation ID is required")
        Long reservationId,

        @NotBlank(message = "Idempotency key is required")
        String idempotencyKey
) {
}
