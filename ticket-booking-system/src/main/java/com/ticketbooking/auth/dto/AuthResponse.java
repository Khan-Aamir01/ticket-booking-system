package com.ticketbooking.auth.dto;

import com.ticketbooking.user.entity.UserRole;

public record AuthResponse(
        String token,
        String tokenType,
        Long userId,
        String email,
        String fullName,
        UserRole role
) {
    public static AuthResponse of(String token, Long userId, String email, String fullName, UserRole role) {
        return new AuthResponse(token, "Bearer", userId, email, fullName, role);
    }
}
