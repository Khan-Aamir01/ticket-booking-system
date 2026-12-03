package com.ticketbooking.auth.service;

import com.ticketbooking.user.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Service responsible for creating, signing, parsing, and validating short-lived access JWTs.
 * Signing secret must be supplied via {@code JWT_SECRET} / {@code jwt.secret} and must be >= 256 bits.
 */
@Slf4j
@Service
public class JwtService {

    private static final String ACCESS_TOKEN_TYPE = "ACCESS";

    @Value("${jwt.secret}")
    private String secretKey;

    @Value("${jwt.expiration:900000}")
    private long jwtExpirationMs;

    @PostConstruct
    void validateConfiguration() {
        getSigningKey();
        if (jwtExpirationMs <= 0) {
            throw new IllegalStateException("jwt.expiration must be positive");
        }
        log.info("Initialized JwtService with access token TTL={}s", jwtExpirationMs / 1000L);
    }

    public long getAccessTokenExpirationSeconds() {
        return Math.max(1L, jwtExpirationMs / 1000L);
    }

    public String generateToken(User user) {
        Map<String, Object> extraClaims = new HashMap<>();
        extraClaims.put("userId", user.getId());
        extraClaims.put("role", "ROLE_" + user.getRole().name());
        extraClaims.put("fullName", user.getFullName());
        extraClaims.put("tokenType", ACCESS_TOKEN_TYPE);
        return buildToken(extraClaims, user.getEmail(), jwtExpirationMs);
    }

    public String generateTokenWithCustomExpiration(User user, long customExpirationMs) {
        Map<String, Object> extraClaims = new HashMap<>();
        extraClaims.put("userId", user.getId());
        extraClaims.put("role", "ROLE_" + user.getRole().name());
        extraClaims.put("fullName", user.getFullName());
        extraClaims.put("tokenType", ACCESS_TOKEN_TYPE);
        return buildToken(extraClaims, user.getEmail(), customExpirationMs);
    }

    private String buildToken(Map<String, Object> extraClaims, String subject, long expiration) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .claims(extraClaims)
                .subject(subject)
                .issuedAt(new Date(now))
                .expiration(new Date(now + expiration))
                .signWith(getSigningKey(), Jwts.SIG.HS256)
                .compact();
    }

    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public Long extractUserId(String token) {
        return extractClaim(token, claims -> claims.get("userId", Long.class));
    }

    public String extractRole(String token) {
        return extractClaim(token, claims -> claims.get("role", String.class));
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    public boolean isTokenValid(String token, UserDetails userDetails) {
        final Claims claims = extractAllClaims(token);
        final String username = claims.getSubject();
        final String tokenType = claims.get("tokenType", String.class);
        boolean validType = tokenType == null || ACCESS_TOKEN_TYPE.equals(tokenType);
        return validType
                && username != null
                && username.equals(userDetails.getUsername())
                && !claims.getExpiration().before(new Date());
    }

    public boolean isTokenExpired(String token) {
        try {
            return extractExpiration(token).before(new Date());
        } catch (ExpiredJwtException e) {
            return true;
        }
    }

    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    public Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private SecretKey getSigningKey() {
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException("JWT secret key must be configured via JWT_SECRET / jwt.secret");
        }
        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(secretKey.trim());
        } catch (Exception e) {
            keyBytes = secretKey.trim().getBytes(StandardCharsets.UTF_8);
        }
        if (keyBytes.length < 32) {
            throw new IllegalStateException("JWT secret key must be at least 256 bits (32 bytes)");
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }
}
