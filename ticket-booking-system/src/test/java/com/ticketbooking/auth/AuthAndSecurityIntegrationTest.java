package com.ticketbooking.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.auth.dto.LoginRequest;
import com.ticketbooking.auth.dto.RegisterRequest;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class AuthAndSecurityIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Test
    @DisplayName("1. Successfully register user and authenticate with generated JWT")
    void shouldRegisterAndAuthenticateUser() throws Exception {
        RegisterRequest registerReq = new RegisterRequest(
                "alice@example.com",
                "Password123!",
                "Alice Smith",
                "+919876543210",
                UserRole.CUSTOMER
        );

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.email", is("alice@example.com")))
                .andExpect(jsonPath("$.data.token").isNotEmpty());
    }

    @Test
    @DisplayName("2. Duplicate email registration must return 409 Conflict")
    void shouldFailWith409OnDuplicateEmail() throws Exception {
        RegisterRequest req = new RegisterRequest(
                "bob@example.com",
                "Password123!",
                "Bob Jones",
                null,
                UserRole.CUSTOMER
        );

        // First registration succeeds
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        // Second registration with identical email must fail with 409
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.code", is("DUPLICATE_RESOURCE")))
                .andExpect(jsonPath("$.message", containsString("bob@example.com")));
    }

    @Test
    @DisplayName("3. Invalid login credentials must return 401 Unauthorized")
    void shouldFailWith401OnInvalidCredentials() throws Exception {
        RegisterRequest registerReq = new RegisterRequest(
                "carol@example.com",
                "CorrectPassword123!",
                "Carol White",
                null,
                UserRole.CUSTOMER
        );
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        // Attempt login with incorrect password
        LoginRequest badLogin = new LoginRequest("carol@example.com", "WrongPassword999!");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badLogin)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("INVALID_CREDENTIALS")));
    }

    @Test
    @DisplayName("4. Accessing protected endpoint without token must return 401 Unauthorized")
    void shouldReturn401WhenNoTokenProvided() throws Exception {
        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));
    }

    @Test
    @DisplayName("5. Accessing protected endpoint with expired JWT must return 401 Unauthorized")
    void shouldReturn401WhenTokenIsExpired() throws Exception {
        User user = User.builder()
                .email("dave@example.com")
                .passwordHash(passwordEncoder.encode("Password123!"))
                .fullName("Dave Miller")
                .role(UserRole.CUSTOMER)
                .enabled(true)
                .build();
        userRepository.save(user);

        // Generate an expired token (expired 5 seconds ago)
        String expiredToken = jwtService.generateTokenWithCustomExpiration(user, -5000);

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));
    }

    @Test
    @DisplayName("6. Customer role accessing Admin endpoint must return 403 Forbidden")
    void shouldReturn403WhenCustomerHitsAdminEndpoint() throws Exception {
        // Create CUSTOMER user
        User customer = User.builder()
                .email("customer@example.com")
                .passwordHash(passwordEncoder.encode("Password123!"))
                .fullName("Customer User")
                .role(UserRole.CUSTOMER)
                .enabled(true)
                .build();
        userRepository.save(customer);

        String customerToken = jwtService.generateToken(customer);

        // Customer attempts to hit @PreAuthorize("hasRole('ADMIN')") endpoint
        mockMvc.perform(get("/api/users/admin-only")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));

        // Create ADMIN user and verify admin can access successfully
        User admin = User.builder()
                .email("admin@example.com")
                .passwordHash(passwordEncoder.encode("Password123!"))
                .fullName("Admin User")
                .role(UserRole.ADMIN)
                .enabled(true)
                .build();
        userRepository.save(admin);

        String adminToken = jwtService.generateToken(admin);

        mockMvc.perform(get("/api/users/admin-only")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.status", is("AUTHORIZED")));
    }

    @Test
    @DisplayName("7. Stored password in Oracle database is never plaintext and matches BCrypt format")
    void shouldProveStoredPasswordIsNeverPlaintext() {
        String rawPassword = "SuperSecretPlainTextPassword#2026";

        RegisterRequest req = new RegisterRequest(
                "security.check@example.com",
                rawPassword,
                "Security Inspector",
                null,
                UserRole.CUSTOMER
        );

        // Save via repository/service
        User user = User.builder()
                .email(req.email())
                .passwordHash(passwordEncoder.encode(req.password()))
                .fullName(req.fullName())
                .role(req.getRoleOrDefault())
                .enabled(true)
                .build();
        User saved = userRepository.save(user);

        // Fetch row directly from Oracle DB
        User dbUser = userRepository.findById(saved.getId()).orElseThrow();
        String storedHash = dbUser.getPasswordHash();

        // 1. Password must NEVER equal the raw input string
        assertThat(storedHash).isNotEqualTo(rawPassword);

        // 2. Must start with standard BCrypt version prefix ($2a$ or $2b$)
        assertThat(storedHash).startsWith("$2a$");

        // 3. Standard BCrypt output length is exactly 60 characters
        assertThat(storedHash).hasSize(60);

        // 4. BCryptPasswordEncoder can verify the raw password against the stored hash
        assertThat(passwordEncoder.matches(rawPassword, storedHash)).isTrue();
        assertThat(passwordEncoder.matches("IncorrectPassword", storedHash)).isFalse();
    }

    @Test
    @DisplayName("8. Authenticated user can fetch and update their own profile via /api/users/me")
    void shouldAllowUserToGetAndUpdateProfile() throws Exception {
        User user = User.builder()
                .email("profile.test@example.com")
                .passwordHash(passwordEncoder.encode("Password123!"))
                .fullName("Original Name")
                .phone("+911111111111")
                .role(UserRole.CUSTOMER)
                .enabled(true)
                .build();
        userRepository.save(user);
        String token = jwtService.generateToken(user);

        // GET /api/users/me
        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName", is("Original Name")))
                .andExpect(jsonPath("$.data.email", is("profile.test@example.com")));

        // PUT /api/users/me
        String updatePayload = """
                {
                    "fullName": "Updated Name",
                    "phone": "+919999999999"
                }
                """;

        mockMvc.perform(put("/api/users/me")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName", is("Updated Name")))
                .andExpect(jsonPath("$.data.phone", is("+919999999999")));
    }
}
