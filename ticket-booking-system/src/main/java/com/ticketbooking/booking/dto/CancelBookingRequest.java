package com.ticketbooking.booking.dto;

import jakarta.validation.constraints.Size;

/**
 * Optional request body when cancelling a booking.
 */
public record CancelBookingRequest(
        @Size(max = 500, message = "Cancellation reason cannot exceed 500 characters")
        String reason
) {
}
