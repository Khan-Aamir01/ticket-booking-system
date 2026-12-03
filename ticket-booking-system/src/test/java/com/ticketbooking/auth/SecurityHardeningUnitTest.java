package com.ticketbooking.auth;

import com.ticketbooking.auth.dto.LoginRequest;
import com.ticketbooking.auth.dto.RefreshTokenRequest;
import com.ticketbooking.auth.dto.RegisterRequest;
import com.ticketbooking.auth.entity.RefreshToken;
import com.ticketbooking.auth.repository.RefreshTokenRepository;
import com.ticketbooking.auth.service.AuthService;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.auth.service.RefreshTokenService;
import com.ticketbooking.booking.dto.CancelBookingRequest;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.common.util.LogMaskingUtils;
import com.ticketbooking.movie.dto.CreateMovieRequest;
import com.ticketbooking.movie.dto.UpdateMovieRequest;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.seat.dto.BulkSeatLayoutRequest;
import com.ticketbooking.seat.dto.RowLayoutRequest;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.dto.CreateShowRequest;
import com.ticketbooking.theatre.dto.CreateScreenRequest;
import com.ticketbooking.theatre.dto.CreateTheatreRequest;
import com.ticketbooking.user.dto.UpdateUserRequest;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Task 26: Security Hardening, Refresh Tokens, Log Masking & DTO Validation Unit Tests")
class SecurityHardeningUnitTest {

    private static Validator validator;

    @Mock private UserRepository userRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private AuthenticationManager authenticationManager;

    @BeforeAll
    static void initValidator() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    @DisplayName("1. JwtService fails fast when JWT secret is missing or shorter than 256 bits")
    void shouldFailFastOnMissingOrWeakJwtSecret() {
        JwtService emptySecretService = new JwtService();
        ReflectionTestUtils.setField(emptySecretService, "secretKey", "   ");
        ReflectionTestUtils.setField(emptySecretService, "jwtExpirationMs", 900_000L);
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(emptySecretService, "validateConfiguration"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");

        JwtService shortSecretService = new JwtService();
        ReflectionTestUtils.setField(shortSecretService, "secretKey", "too-short-secret");
        ReflectionTestUtils.setField(shortSecretService, "jwtExpirationMs", 900_000L);
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(shortSecretService, "validateConfiguration"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("256 bits");
    }

    @Test
    @DisplayName("2. JwtService enforces ACCESS tokenType claim and 15-minute expiration TTL")
    void shouldRejectNonAccessTokenType() {
        String strongSecret = "dGVzdC1vbmx5LWp3dC1zZWNyZXQta2V5LTI1Ni1iaXQtZm9yLWludGVncmF0aW9uLXRlc3Rz";
        JwtService jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secretKey", strongSecret);
        ReflectionTestUtils.setField(jwtService, "jwtExpirationMs", 900_000L);
        ReflectionTestUtils.invokeMethod(jwtService, "validateConfiguration");

        assertThat(jwtService.getAccessTokenExpirationSeconds()).isEqualTo(900L);

        User user = User.builder().email("alice@mail.com").fullName("Alice").role(UserRole.CUSTOMER).build();
        ReflectionTestUtils.setField(user, "id", 1L);

        String accessToken = jwtService.generateToken(user);
        var userDetails = new org.springframework.security.core.userdetails.User(
                "alice@mail.com", "hash", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        assertThat(jwtService.isTokenValid(accessToken, userDetails)).isTrue();

        // Forge a token with tokenType=REFRESH signed by the same secret -> must be rejected as access token
        byte[] decoded = Base64.getDecoder().decode(strongSecret);
        String wrongTypeToken = Jwts.builder()
                .subject("alice@mail.com")
                .claim("tokenType", "REFRESH")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(decoded), Jwts.SIG.HS256)
                .compact();

        assertThat(jwtService.isTokenValid(wrongTypeToken, userDetails)).isFalse();
    }

    @Test
    @DisplayName("3. RefreshTokenService stores SHA-256 hash only, rotates tokens, and revokes on replay")
    void shouldHashRotateAndDetectReplayOfRefreshTokens() {
        RefreshTokenService service = new RefreshTokenService(refreshTokenRepository);
        ReflectionTestUtils.setField(service, "refreshEnabled", true);
        ReflectionTestUtils.setField(service, "refreshExpirationMs", 604_800_000L);

        User user = User.builder().email("bob@mail.com").fullName("Bob").role(UserRole.CUSTOMER).enabled(true).build();
        ReflectionTestUtils.setField(user, "id", 42L);

        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

        String rawToken = service.issueRefreshToken(user);
        assertThat(rawToken).isNotBlank();
        String expectedHash = RefreshTokenService.sha256Hex(rawToken);
        assertThat(expectedHash).hasSize(64).isNotEqualTo(rawToken);

        RefreshToken storedActive = RefreshToken.builder()
                .id(1L).user(user).tokenHash(expectedHash)
                .expiresAt(Instant.now().plusSeconds(3600)).build();
        when(refreshTokenRepository.findByTokenHash(expectedHash)).thenReturn(Optional.of(storedActive));

        var rotated = service.rotateRefreshToken(rawToken);
        assertThat(rotated.user()).isEqualTo(user);
        assertThat(rotated.newRefreshToken()).isNotBlank().isNotEqualTo(rawToken);
        assertThat(storedActive.isRevoked()).isTrue();

        // Replaying the already-revoked token must throw and revoke active tokens for the user
        when(refreshTokenRepository.findByUserIdAndRevokedAtIsNull(42L)).thenReturn(List.of());
        assertThatThrownBy(() -> service.rotateRefreshToken(rawToken))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("revoked");
        verify(refreshTokenRepository).findByUserIdAndRevokedAtIsNull(42L);
    }

    @Test
    @DisplayName("4. AuthService prevents self-registration role escalation into ADMIN or THEATRE_MANAGER")
    void shouldRejectPrivilegeEscalationDuringSelfRegistration() {
        JwtService jwtService = mock(JwtService.class);
        AuthService authService = new AuthService(userRepository, new BCryptPasswordEncoder(), jwtService, authenticationManager);

        RegisterRequest adminEscalation = new RegisterRequest(
                "attacker@mail.com", "Password123!", "Attacker", "+919999999999", UserRole.ADMIN);
        assertThatThrownBy(() -> authService.register(adminEscalation))
                .isInstanceOf(AccessDeniedException.class);

        RegisterRequest managerEscalation = new RegisterRequest(
                "attacker2@mail.com", "Password123!", "Attacker", "+919999999999", UserRole.THEATRE_MANAGER);
        assertThatThrownBy(() -> authService.register(managerEscalation))
                .isInstanceOf(AccessDeniedException.class);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("5. LogMaskingUtils redacts user emails before writing to logs")
    void shouldMaskEmailsInLogs() {
        assertThat(LogMaskingUtils.maskEmail("alice.smith@example.com")).isEqualTo("a***@example.com");
        assertThat(LogMaskingUtils.maskEmail("invalid")).isEqualTo("***");
        assertThat(LogMaskingUtils.maskEmail(null)).isEqualTo("***");
    }

    @Test
    @DisplayName("6. Every Request DTO enforces Jakarta Bean Validation constraints on malformed/oversized inputs")
    void shouldValidateAllRequestDtos() {
        assertViolations(new RegisterRequest("not-an-email", "short", "", "abc", UserRole.CUSTOMER));
        assertViolations(new LoginRequest("bad", ""));
        assertViolations(new RefreshTokenRequest("  "));
        assertViolations(new UpdateUserRequest("", "not-a-phone"));
        assertViolations(new CreateReservationRequest(-1L, List.of(-5L), ""));
        assertViolations(new CreateBookingRequest(0L, ""));
        assertViolations(new CancelBookingRequest("x".repeat(501)));
        assertViolations(new InitiatePaymentRequest(-10L, null, "", "US1"));
        assertViolations(new PaymentCallbackRequest(null, "x".repeat(101), null, null, null));
        assertViolations(new CreateShowRequest(0L, -2L, null, null, -5, new BigDecimal("-1"), Map.of(), null));
        assertViolations(new CreateMovieRequest("", null, List.of(""), "", 0, null, null, null));
        assertViolations(new UpdateMovieRequest("", null, List.of(""), "", 999, null, null, null, true));
        assertViolations(new CreateTheatreRequest("", "", "", null, null, null, "bad-email", -1L));
        assertViolations(new CreateScreenRequest("", 0, null));
        assertViolations(new BulkSeatLayoutRequest(List.of(""), 0, SeatType.REGULAR, List.of(new RowLayoutRequest("", 0, null))));
    }

    private <T> void assertViolations(T dto) {
        Set<ConstraintViolation<T>> violations = validator.validate(dto);
        assertThat(violations)
                .as("Expected validation failures for %s", dto.getClass().getSimpleName())
                .isNotEmpty();
    }
}
