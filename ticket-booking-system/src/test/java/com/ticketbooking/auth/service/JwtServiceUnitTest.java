package com.ticketbooking.auth.service;

import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class JwtServiceUnitTest {

    private JwtService jwtService;

    // 256-bit secret key for testing (64 hex characters)
    private static final String TEST_SECRET = "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970";
    private static final long EXPIRATION_MS = 3600000; // 1 hour

    @BeforeEach
    void setUp() {
        jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secretKey", TEST_SECRET);
        ReflectionTestUtils.setField(jwtService, "jwtExpirationMs", EXPIRATION_MS);
    }

    @Test
    @DisplayName("Should generate token with claims and validate correctly")
    void shouldGenerateAndValidateToken() {
        User user = User.builder()
                .email("john.doe@example.com")
                .fullName("John Doe")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(user, "id", 100L);

        String token = jwtService.generateToken(user);
        assertThat(token).isNotBlank();

        String username = jwtService.extractUsername(token);
        assertThat(username).isEqualTo("john.doe@example.com");

        Long userId = jwtService.extractUserId(token);
        assertThat(userId).isEqualTo(100L);

        String role = jwtService.extractRole(token);
        assertThat(role).isEqualTo("ROLE_CUSTOMER");

        UserDetails userDetails = new org.springframework.security.core.userdetails.User(
                "john.doe@example.com",
                "dummy",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
        );

        boolean isValid = jwtService.isTokenValid(token, userDetails);
        assertThat(isValid).isTrue();
    }

    @Test
    @DisplayName("Should detect expired token")
    void shouldDetectExpiredToken() {
        User user = User.builder()
                .email("expired@example.com")
                .fullName("Expired User")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(user, "id", 101L);

        // Generate token with negative expiration (-5 seconds)
        String expiredToken = jwtService.generateTokenWithCustomExpiration(user, -5000);

        boolean isExpired = jwtService.isTokenExpired(expiredToken);
        assertThat(isExpired).isTrue();
    }

    @Test
    @DisplayName("Should return false when user details username does not match token subject")
    void shouldFailValidationWhenUsernameMismatched() {
        User user = User.builder()
                .email("user1@example.com")
                .fullName("User One")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(user, "id", 102L);

        String token = jwtService.generateToken(user);

        UserDetails differentUser = new org.springframework.security.core.userdetails.User(
                "user2@example.com",
                "dummy",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
        );

        boolean isValid = jwtService.isTokenValid(token, differentUser);
        assertThat(isValid).isFalse();
    }
}
