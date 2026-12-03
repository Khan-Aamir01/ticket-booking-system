package com.ticketbooking.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for refreshing or revoking an active refresh token.
 */
public record RefreshTokenRequest(
        @NotBlank(message = "Refresh token is required")
        @Size(max = 512, message = "Refresh token length is invalid")
        String refreshToken
) {
}
