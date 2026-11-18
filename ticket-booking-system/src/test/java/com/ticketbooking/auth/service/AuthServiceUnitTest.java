package com.ticketbooking.auth.service;

import com.ticketbooking.auth.dto.AuthResponse;
import com.ticketbooking.auth.dto.LoginRequest;
import com.ticketbooking.auth.dto.RegisterRequest;
import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceUnitTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private JwtService jwtService;

    @Mock
    private AuthenticationManager authenticationManager;

    private PasswordEncoder passwordEncoder;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        authService = new AuthService(userRepository, passwordEncoder, jwtService, authenticationManager);
    }

    @Test
    @DisplayName("Password must be hashed with BCrypt and NEVER stored as plaintext")
    void shouldHashPasswordWithBCryptAndNeverStorePlaintext() {
        String rawPassword = "MySecurePassword123!";
        RegisterRequest req = new RegisterRequest(
                "secure.user@example.com",
                rawPassword,
                "Secure User",
                "+919876543210",
                UserRole.CUSTOMER
        );

        when(userRepository.existsByEmail("secure.user@example.com")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            ReflectionTestUtils.setField(u, "id", 1L);
            return u;
        });
        when(jwtService.generateToken(any(User.class))).thenReturn("mock.jwt.token");

        AuthResponse response = authService.register(req);

        assertThat(response).isNotNull();
        assertThat(response.token()).isEqualTo("mock.jwt.token");

        // Verify captured user saved in repository
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User savedUser = userCaptor.getValue();

        // Stored password hash must NOT be equal to raw password
        assertThat(savedUser.getPasswordHash()).isNotEqualTo(rawPassword);
        // Must follow BCrypt prefix convention ($2a$ or $2b$)
        assertThat(savedUser.getPasswordHash()).startsWith("$2a$");
        // Must verify correctly against raw password using password encoder
        assertThat(passwordEncoder.matches(rawPassword, savedUser.getPasswordHash())).isTrue();
    }

    @Test
    @DisplayName("Should throw DuplicateResourceException on duplicate email registration")
    void shouldThrowDuplicateResourceExceptionWhenEmailExists() {
        RegisterRequest req = new RegisterRequest(
                "duplicate@example.com",
                "Password123!",
                "Duplicate User",
                null,
                UserRole.CUSTOMER
        );

        when(userRepository.existsByEmail("duplicate@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(req))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("duplicate@example.com");

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    @DisplayName("Should authenticate and return JWT on valid login")
    void shouldAuthenticateAndReturnJwtOnValidLogin() {
        LoginRequest req = new LoginRequest("valid@example.com", "CorrectPassword123!");

        User existingUser = User.builder()
                .email("valid@example.com")
                .passwordHash(passwordEncoder.encode("CorrectPassword123!"))
                .fullName("Valid User")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(existingUser, "id", 5L);

        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenReturn(new UsernamePasswordAuthenticationToken(req.email(), req.password()));
        when(userRepository.findByEmail("valid@example.com")).thenReturn(Optional.of(existingUser));
        when(jwtService.generateToken(existingUser)).thenReturn("valid.jwt.token");

        AuthResponse response = authService.login(req);

        assertThat(response).isNotNull();
        assertThat(response.email()).isEqualTo("valid@example.com");
        assertThat(response.token()).isEqualTo("valid.jwt.token");
        verify(authenticationManager).authenticate(any(UsernamePasswordAuthenticationToken.class));
    }

    @Test
    @DisplayName("Should throw BadCredentialsException when authentication manager fails")
    void shouldThrowBadCredentialsExceptionOnInvalidPassword() {
        LoginRequest req = new LoginRequest("valid@example.com", "WrongPassword!");

        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenThrow(new BadCredentialsException("Bad credentials"));

        assertThatThrownBy(() -> authService.login(req))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Bad credentials");

        verify(userRepository, never()).findByEmail(anyString());
    }
}
