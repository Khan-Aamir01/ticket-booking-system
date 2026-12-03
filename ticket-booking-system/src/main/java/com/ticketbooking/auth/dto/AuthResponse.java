package com.ticketbooking.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketbooking.user.entity.UserRole;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuthResponse(
        String token,
        String refreshToken,
        String tokenType,
        Long expiresInSeconds,
        Long userId,
        String email,
        String fullName,
        UserRole role
) {
    public static AuthResponse of(String token, Long userId, String email, String fullName, UserRole role) {
        return new AuthResponse(token, null, "Bearer", null, userId, email, fullName, role);
    }

    public static AuthResponse of(
            String token,
            String refreshToken,
            Long expiresInSeconds,
            Long userId,
            String email,
            String fullName,
            UserRole role
    ) {
        return new AuthResponse(token, refreshToken, "Bearer", expiresInSeconds, userId, email, fullName, role);
    }
}
