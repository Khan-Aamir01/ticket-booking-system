package com.ticketbooking.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.auth.controller.AuthController;
import com.ticketbooking.auth.service.AuthService;
import com.ticketbooking.auth.service.CustomUserDetailsService;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.config.CustomAccessDeniedHandler;
import com.ticketbooking.config.JwtAuthenticationEntryPoint;
import com.ticketbooking.config.JwtAuthenticationFilter;
import com.ticketbooking.config.SecurityConfig;
import com.ticketbooking.user.controller.UserController;
import com.ticketbooking.user.dto.UserProfileResponse;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import com.ticketbooking.user.service.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Collections;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, UserController.class})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        JwtService.class
})
class SecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @MockBean
    private AuthService authService;

    @MockBean
    private UserService userService;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    @MockBean
    private UserRepository userRepository;

    @Test
    @DisplayName("Unauthorized access without token must return 401")
    void shouldReturn401WhenNoTokenProvided() throws Exception {
        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.message", containsString("Full authentication is required")));
    }

    @Test
    @DisplayName("Customer accessing admin endpoint must return 403 Forbidden")
    void shouldReturn403WhenCustomerHitsAdminApi() throws Exception {
        User customer = User.builder()
                .email("customer@example.com")
                .fullName("Customer One")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(customer, "id", 10L);

        String customerToken = jwtService.generateToken(customer);

        org.springframework.security.core.userdetails.UserDetails userDetails =
                new org.springframework.security.core.userdetails.User(
                        "customer@example.com",
                        "password",
                        Collections.singletonList(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
                );

        when(userDetailsService.loadUserByUsername("customer@example.com")).thenReturn(userDetails);

        mockMvc.perform(get("/api/users/admin-only")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")))
                .andExpect(jsonPath("$.message", containsString("Access Denied")));
    }

    @Test
    @DisplayName("Admin accessing admin endpoint must return 200 OK")
    void shouldAllowAdminToAccessAdminApi() throws Exception {
        User admin = User.builder()
                .email("admin@example.com")
                .fullName("Admin Super")
                .role(UserRole.ADMIN)
                .build();
        ReflectionTestUtils.setField(admin, "id", 20L);

        String adminToken = jwtService.generateToken(admin);

        org.springframework.security.core.userdetails.UserDetails userDetails =
                new org.springframework.security.core.userdetails.User(
                        "admin@example.com",
                        "password",
                        Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"))
                );

        when(userDetailsService.loadUserByUsername("admin@example.com")).thenReturn(userDetails);

        mockMvc.perform(get("/api/users/admin-only")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.message", containsString("Welcome Admin admin@example.com")))
                .andExpect(jsonPath("$.data.status", is("AUTHORIZED")));
    }

    @Test
    @DisplayName("Expired JWT must return 401 Unauthorized")
    void shouldReturn401WhenJwtIsExpired() throws Exception {
        User user = User.builder()
                .email("expired@example.com")
                .fullName("Expired User")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(user, "id", 30L);

        // Expired 10 seconds ago
        String expiredToken = jwtService.generateTokenWithCustomExpiration(user, -10000);

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));
    }

    @Test
    @DisplayName("Valid JWT accessing /api/users/me returns authenticated user profile")
    void shouldReturnUserProfileForValidToken() throws Exception {
        User user = User.builder()
                .email("alice@example.com")
                .fullName("Alice Wonderland")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(user, "id", 40L);

        String token = jwtService.generateToken(user);

        org.springframework.security.core.userdetails.UserDetails userDetails =
                new org.springframework.security.core.userdetails.User(
                        "alice@example.com",
                        "password",
                        Collections.singletonList(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
                );

        when(userDetailsService.loadUserByUsername("alice@example.com")).thenReturn(userDetails);
        when(userService.getProfileByEmail("alice@example.com")).thenReturn(
                new UserProfileResponse(40L, "alice@example.com", "Alice Wonderland", "+919999999999", UserRole.CUSTOMER, true, Instant.now())
        );
        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.email", is("alice@example.com")))
                .andExpect(jsonPath("$.data.fullName", is("Alice Wonderland")));
    }
}
