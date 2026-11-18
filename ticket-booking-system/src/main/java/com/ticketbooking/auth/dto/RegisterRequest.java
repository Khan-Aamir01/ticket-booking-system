package com.ticketbooking.auth.dto;

import com.ticketbooking.user.entity.UserRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Invalid email format")
        String email,

        @NotBlank(message = "Password is required")
        @Size(min = 8, message = "Password must be at least 8 characters long")
        String password,

        @NotBlank(message = "Full name is required")
        String fullName,

        String phone,

        UserRole role
) {
    public UserRole getRoleOrDefault() {
        return role != null ? role : UserRole.CUSTOMER;
    }
}
