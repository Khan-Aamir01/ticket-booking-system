package com.ticketbooking.theatre.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Request payload for creating a new cinema theatre venue.
 */
public record CreateTheatreRequest(
        @NotBlank(message = "Theatre name is required")
        @Size(max = 255, message = "Theatre name must not exceed 255 characters")
        String name,

        @NotBlank(message = "Address is required")
        @Size(max = 500, message = "Address must not exceed 500 characters")
        String address,

        @NotBlank(message = "City is required")
        @Size(max = 100, message = "City must not exceed 100 characters")
        String city,

        @Size(max = 100, message = "State must not exceed 100 characters")
        String state,

        @Size(max = 10, message = "Pincode must not exceed 10 characters")
        String pincode,

        @Size(max = 20, message = "Phone must not exceed 20 characters")
        String phone,

        @Email(message = "Invalid manager email format")
        @Size(max = 255, message = "Manager email must not exceed 255 characters")
        String managerEmail,

        @Positive(message = "Manager ID must be positive")
        Long managerId
) {
}
