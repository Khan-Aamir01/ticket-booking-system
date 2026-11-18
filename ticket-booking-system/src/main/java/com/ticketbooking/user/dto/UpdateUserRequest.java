package com.ticketbooking.user.dto;

import jakarta.validation.constraints.NotBlank;

public record UpdateUserRequest(
        @NotBlank(message = "Full name cannot be blank")
        String fullName,

        String phone
) {}
