package com.ticketbooking.auth.service;

import com.ticketbooking.auth.entity.RefreshToken;
import com.ticketbooking.auth.repository.RefreshTokenRepository;
import com.ticketbooking.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Manages optional opaque rotating refresh tokens stored as SHA-256 digests in Oracle.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final RefreshTokenRepository refreshTokenRepository;

    @Value("${jwt.refresh.enabled:true}")
    private boolean refreshEnabled;

    @Value("${jwt.refresh.expiration-ms:604800000}")
    private long refreshExpirationMs;

    public boolean isRefreshEnabled() {
        return refreshEnabled;
    }

    /**
     * Generates a cryptographically random opaque refresh token and stores only its SHA-256 digest.
     *
     * @return plaintext token to return to caller once, or {@code null} if refresh tokens are disabled
     */
    @Transactional
    public String issueRefreshToken(User user) {
        if (!refreshEnabled) {
            return null;
        }
        byte[] randomBytes = new byte[48];
        SECURE_RANDOM.nextBytes(randomBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);

        Instant now = Instant.now();
        RefreshToken entity = RefreshToken.builder()
                .user(user)
                .tokenHash(sha256Hex(rawToken))
                .createdAt(now)
                .expiresAt(now.plusMillis(refreshExpirationMs))
                .build();
        refreshTokenRepository.save(entity);
        log.debug("Issued rotating refresh token for userId={}", user.getId());
        return rawToken;
    }

    /**
     * Validates an incoming refresh token, revokes it (rotation), and issues a fresh pair.
     */
    @Transactional
    public RotatedRefreshToken rotateRefreshToken(String rawRefreshToken) {
        if (!refreshEnabled) {
            throw new BadCredentialsException("Refresh tokens are disabled");
        }
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new BadCredentialsException("Invalid refresh token");
        }

        String hash = sha256Hex(rawRefreshToken.trim());
        RefreshToken stored = refreshTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));

        Instant now = Instant.now();
        if (stored.isRevoked()) {
            // Replay of a revoked refresh token: revoke remaining active tokens for this user
            revokeAllActiveForUser(stored.getUser().getId(), now);
            throw new BadCredentialsException("Refresh token has already been revoked");
        }
        if (stored.isExpired(now)) {
            stored.setRevokedAt(now);
            refreshTokenRepository.save(stored);
            throw new BadCredentialsException("Refresh token has expired");
        }

        User user = stored.getUser();
        if (!user.isEnabled()) {
            throw new BadCredentialsException("User account is disabled");
        }

        stored.setRevokedAt(now);
        refreshTokenRepository.save(stored);

        String newRawRefreshToken = issueRefreshToken(user);
        return new RotatedRefreshToken(user, newRawRefreshToken);
    }

    @Transactional
    public void revokeRefreshToken(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String hash = sha256Hex(rawRefreshToken.trim());
        refreshTokenRepository.findByTokenHash(hash).ifPresent(token -> {
            if (!token.isRevoked()) {
                token.setRevokedAt(Instant.now());
                refreshTokenRepository.save(token);
            }
        });
    }

    private void revokeAllActiveForUser(Long userId, Instant now) {
        var active = refreshTokenRepository.findByUserIdAndRevokedAtIsNull(userId);
        for (RefreshToken t : active) {
            t.setRevokedAt(now);
        }
        if (!active.isEmpty()) {
            refreshTokenRepository.saveAll(active);
            log.warn("Revoked {} active refresh token(s) after token replay detection for userId={}",
                    active.size(), userId);
        }
    }

    public static String sha256Hex(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public record RotatedRefreshToken(User user, String newRefreshToken) {
    }
}
