package com.ticketbooking.reservation.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.auth.service.CustomUserDetailsService;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.config.CustomAccessDeniedHandler;
import com.ticketbooking.config.JwtAuthenticationEntryPoint;
import com.ticketbooking.config.JwtAuthenticationFilter;
import com.ticketbooking.config.SecurityConfig;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.dto.ReservedSeatDto;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.service.ReservationService;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ReservationController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        JwtService.class
})
class ReservationControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @MockBean
    private ReservationService reservationService;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    private String generateToken(String email, UserRole role) {
        User user = User.builder()
                .email(email)
                .fullName("Test User")
                .role(role)
                .build();
        ReflectionTestUtils.setField(user, "id", 1L);

        org.springframework.security.core.userdetails.UserDetails userDetails =
                new org.springframework.security.core.userdetails.User(
                        email,
                        "password",
                        Collections.singletonList(new SimpleGrantedAuthority("ROLE_" + role.name()))
                );

        when(userDetailsService.loadUserByUsername(email)).thenReturn(userDetails);
        return jwtService.generateToken(user);
    }

    @Test
    @DisplayName("POST /api/reservations creates reservation hold (201 Created)")
    void shouldCreateReservation() throws Exception {
        String token = generateToken("customer@mail.com", UserRole.CUSTOMER);

        CreateReservationRequest request = new CreateReservationRequest(
                1L, List.of(101L, 102L), UUID.randomUUID().toString()
        );

        ReservationResponse response = new ReservationResponse(
                50L, UUID.randomUUID().toString(), request.idempotencyKey(),
                1L, "customer@mail.com", 1L, "Dune 2", "PVR", "Screen 1",
                ReservationStatus.HELD, new BigDecimal("600.00"),
                Instant.now().plusSeconds(300),
                List.of(new ReservedSeatDto(101L, 1L, "A1", "A", SeatType.REGULAR, new BigDecimal("300.00"))),
                Instant.now()
        );

        when(reservationService.createReservation(any(CreateReservationRequest.class), any(Authentication.class)))
                .thenReturn(response);

        mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.id", is(50)))
                .andExpect(jsonPath("$.data.status", is("HELD")))
                .andExpect(jsonPath("$.data.totalAmount", is(600.00)));
    }

    @Test
    @DisplayName("POST /api/reservations returns 409 Conflict when seats are unavailable")
    void shouldReturn409WhenSeatsUnavailable() throws Exception {
        String token = generateToken("customer@mail.com", UserRole.CUSTOMER);

        CreateReservationRequest request = new CreateReservationRequest(
                1L, List.of(101L), UUID.randomUUID().toString()
        );

        when(reservationService.createReservation(any(CreateReservationRequest.class), any(Authentication.class)))
                .thenThrow(new SeatUnavailableException(1L, List.of("A1")));

        mockMvc.perform(post("/api/reservations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("SEAT_UNAVAILABLE")));
    }

    @Test
    @DisplayName("POST /api/reservations returns 401 Unauthorized when unauthenticated")
    void shouldReturn401WhenUnauthenticated() throws Exception {
        CreateReservationRequest request = new CreateReservationRequest(
                1L, List.of(101L), UUID.randomUUID().toString()
        );

        mockMvc.perform(post("/api/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GET /api/reservations/{id} returns reservation for owner")
    void shouldGetReservationForOwner() throws Exception {
        String token = generateToken("customer@mail.com", UserRole.CUSTOMER);

        ReservationResponse response = new ReservationResponse(
                50L, "token-xyz", "key-xyz", 1L, "customer@mail.com", 1L,
                "Dune 2", "PVR", "Screen 1", ReservationStatus.HELD,
                new BigDecimal("300.00"), Instant.now().plusSeconds(300),
                Collections.emptyList(), Instant.now()
        );

        when(reservationService.getReservationById(eq(50L), any(Authentication.class)))
                .thenReturn(response);

        mockMvc.perform(get("/api/reservations/50")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id", is(50)))
                .andExpect(jsonPath("$.data.status", is("HELD")));
    }

    @Test
    @DisplayName("GET /api/reservations/{id} returns 403 Forbidden when unauthorized user accesses reservation")
    void shouldReturn403WhenUnauthorizedAccess() throws Exception {
        String token = generateToken("other@mail.com", UserRole.CUSTOMER);

        when(reservationService.getReservationById(eq(50L), any(Authentication.class)))
                .thenThrow(new AccessDeniedException("You are not authorized to view this reservation"));

        mockMvc.perform(get("/api/reservations/50")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
    }

    @Test
    @DisplayName("GET /api/reservations/token/{token} requires JWT (401) and enforces ownership (403/200)")
    void shouldEnforceAuthAndOwnershipForGetReservationByToken() throws Exception {
        // 1. Unauthenticated caller receives 401
        mockMvc.perform(get("/api/reservations/token/token-private-123"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));

        // 2. Different customer receives 403
        String otherToken = generateToken("other@mail.com", UserRole.CUSTOMER);
        when(reservationService.getReservationByToken(eq("token-private-123"), any(Authentication.class)))
                .thenThrow(new AccessDeniedException("You are not authorized to view this reservation"));
        mockMvc.perform(get("/api/reservations/token/token-private-123")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));

        // 3. Owner receives 200 OK
        String ownerToken = generateToken("customer@mail.com", UserRole.CUSTOMER);
        ReservationResponse response = new ReservationResponse(
                50L, "token-private-123", "key-private-123", 1L, "customer@mail.com", 1L,
                "Dune 2", "PVR", "Screen 1", ReservationStatus.HELD,
                new BigDecimal("300.00"), Instant.now().plusSeconds(300),
                Collections.emptyList(), Instant.now()
        );
        when(reservationService.getReservationByToken(eq("token-private-123"), any(Authentication.class)))
                .thenReturn(response);

        mockMvc.perform(get("/api/reservations/token/token-private-123")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservationToken", is("token-private-123")));
    }
}
