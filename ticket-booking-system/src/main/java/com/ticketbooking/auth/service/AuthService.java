package com.ticketbooking.auth.service;

import com.ticketbooking.auth.dto.AuthResponse;
import com.ticketbooking.auth.dto.LoginRequest;
import com.ticketbooking.auth.dto.RefreshTokenRequest;
import com.ticketbooking.auth.dto.RegisterRequest;
import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service managing user registration, credential login, and optional refresh-token rotation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;

    @Autowired(required = false)
    private RefreshTokenService refreshTokenService;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        // Prevent self-registration privilege escalation into ADMIN or THEATRE_MANAGER
        if (request.role() != null && request.role() != UserRole.CUSTOMER) {
            throw new AccessDeniedException("Self-registration is only allowed for CUSTOMER role");
        }

        String normalizedEmail = request.email().trim().toLowerCase();

        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new DuplicateResourceException("User", "email", normalizedEmail);
        }

        User user = User.builder()
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(request.password()))
                .fullName(request.fullName().trim())
                .phone(request.phone() != null ? request.phone().trim() : null)
                .role(UserRole.CUSTOMER)
                .enabled(true)
                .build();

        User savedUser = userRepository.save(user);
        log.info("Registered new userId={} with role={}", savedUser.getId(), savedUser.getRole());

        return buildAuthResponse(savedUser);
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase();

        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(normalizedEmail, request.password())
        );

        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User", normalizedEmail));

        log.info("User logged in successfully: userId={}", user.getId());
        return buildAuthResponse(user);
    }

    @Transactional
    public AuthResponse refresh(RefreshTokenRequest request) {
        if (refreshTokenService == null) {
            throw new IllegalStateException("RefreshTokenService is not configured");
        }
        var rotated = refreshTokenService.rotateRefreshToken(request.refreshToken());
        User user = rotated.user();
        String accessToken = jwtService.generateToken(user);
        log.info("Rotated refresh token and issued short-lived access JWT for userId={}", user.getId());
        return AuthResponse.of(
                accessToken,
                rotated.newRefreshToken(),
                jwtService.getAccessTokenExpirationSeconds(),
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole()
        );
    }

    @Transactional
    public void logout(RefreshTokenRequest request) {
        if (refreshTokenService != null && request != null) {
            refreshTokenService.revokeRefreshToken(request.refreshToken());
        }
    }

    private AuthResponse buildAuthResponse(User user) {
        String accessToken = jwtService.generateToken(user);
        String refreshToken = (refreshTokenService != null && refreshTokenService.isRefreshEnabled())
                ? refreshTokenService.issueRefreshToken(user)
                : null;
        return AuthResponse.of(
                accessToken,
                refreshToken,
                jwtService.getAccessTokenExpirationSeconds(),
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole()
        );
    }
}
