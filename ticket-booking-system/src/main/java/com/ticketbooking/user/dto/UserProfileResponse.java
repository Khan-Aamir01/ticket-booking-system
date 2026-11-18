package com.ticketbooking.user.dto;

import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;

import java.time.Instant;

public record UserProfileResponse(
        Long id,
        String email,
        String fullName,
        String phone,
        UserRole role,
        boolean enabled,
        Instant createdAt
) {
    public static UserProfileResponse fromEntity(User user) {
        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getPhone(),
                user.getRole(),
                user.isEnabled(),
                user.getCreatedAt()
        );
    }
}
