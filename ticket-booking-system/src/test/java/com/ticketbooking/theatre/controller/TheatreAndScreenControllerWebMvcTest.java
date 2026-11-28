package com.ticketbooking.theatre.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.auth.service.CustomUserDetailsService;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.config.CustomAccessDeniedHandler;
import com.ticketbooking.config.JwtAuthenticationEntryPoint;
import com.ticketbooking.config.JwtAuthenticationFilter;
import com.ticketbooking.config.SecurityConfig;
import com.ticketbooking.seat.dto.BulkSeatLayoutRequest;
import com.ticketbooking.seat.dto.RowLayoutRequest;
import com.ticketbooking.seat.dto.SeatLayoutResponse;
import com.ticketbooking.seat.dto.SeatResponse;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.service.SeatService;
import com.ticketbooking.theatre.dto.CreateScreenRequest;
import com.ticketbooking.theatre.dto.CreateTheatreRequest;
import com.ticketbooking.theatre.dto.ScreenResponse;
import com.ticketbooking.theatre.dto.TheatreResponse;
import com.ticketbooking.theatre.entity.ScreenType;
import com.ticketbooking.theatre.service.TheatreService;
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

import java.time.Instant;
import java.util.Collections;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {TheatreController.class, ScreenController.class})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        JwtService.class
})
class TheatreAndScreenControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @MockBean
    private TheatreService theatreService;

    @MockBean
    private SeatService seatService;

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
    @DisplayName("POST /api/theatres by ADMIN creates theatre successfully")
    void shouldAllowAdminToCreateTheatre() throws Exception {
        String adminToken = generateToken("admin@system.com", UserRole.ADMIN);

        CreateTheatreRequest request = new CreateTheatreRequest(
                "PVR Forum", "Hosur Road", "Bangalore", "Karnataka", "560029", "+9180999999", null, null
        );

        TheatreResponse response = new TheatreResponse(
                1L, "PVR Forum", "Hosur Road", "Bangalore", "Karnataka", "560029", "+9180999999",
                null, null, true, Instant.now(), Instant.now()
        );

        when(theatreService.createTheatre(any(CreateTheatreRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/theatres")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.id", is(1)))
                .andExpect(jsonPath("$.data.name", is("PVR Forum")));
    }

    @Test
    @DisplayName("POST /api/theatres by CUSTOMER returns 403 Forbidden")
    void shouldRejectCustomerCreatingTheatre() throws Exception {
        String customerToken = generateToken("customer@mail.com", UserRole.CUSTOMER);

        CreateTheatreRequest request = new CreateTheatreRequest(
                "PVR Forum", "Hosur Road", "Bangalore", null, null, null, null, null
        );

        mockMvc.perform(post("/api/theatres")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
    }

    @Test
    @DisplayName("POST /api/theatres/{id}/screens by assigned manager creates screen successfully")
    void shouldAllowAssignedManagerToCreateScreen() throws Exception {
        String managerToken = generateToken("manager@theatre.com", UserRole.THEATRE_MANAGER);

        CreateScreenRequest req = new CreateScreenRequest("Audi 1", 150, ScreenType.IMAX);
        ScreenResponse res = new ScreenResponse(
                10L, 1L, "PVR Forum", "Audi 1", 150, ScreenType.IMAX, true, Instant.now(), Instant.now()
        );

        when(theatreService.createScreen(eq(1L), any(CreateScreenRequest.class), any(Authentication.class)))
                .thenReturn(res);

        mockMvc.perform(post("/api/theatres/1/screens")
                        .header("Authorization", "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.name", is("Audi 1")))
                .andExpect(jsonPath("$.data.screenType", is("IMAX")));
    }

    @Test
    @DisplayName("POST /api/theatres/{id}/screens by unassigned manager returns 403 Forbidden")
    void shouldRejectUnassignedManagerCreatingScreen() throws Exception {
        String managerToken = generateToken("unassigned.mgr@theatre.com", UserRole.THEATRE_MANAGER);

        CreateScreenRequest req = new CreateScreenRequest("Audi 1", 150, ScreenType.IMAX);

        when(theatreService.createScreen(eq(1L), any(CreateScreenRequest.class), any(Authentication.class)))
                .thenThrow(new AccessDeniedException("Access Denied: You are not the assigned manager for theatre 'PVR Forum'"));

        mockMvc.perform(post("/api/theatres/1/screens")
                        .header("Authorization", "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")))
                .andExpect(jsonPath("$.message", containsString("You are not the assigned manager")));
    }

    @Test
    @DisplayName("POST /api/screens/{id}/seats bulk layout creation success")
    void shouldCreateBulkSeatsSuccessfully() throws Exception {
        String adminToken = generateToken("admin@system.com", UserRole.ADMIN);

        BulkSeatLayoutRequest req = new BulkSeatLayoutRequest(
                null, null, null,
                List.of(
                        new RowLayoutRequest("A", 10, SeatType.RECLINER),
                        new RowLayoutRequest("B", 10, SeatType.PREMIUM)
                )
        );

        SeatLayoutResponse res = new SeatLayoutResponse(
                10L, "Audi 1", 1L, "PVR Forum", 150, 20,
                List.of(
                        new SeatResponse(1L, 10L, "A1", "A", SeatType.RECLINER),
                        new SeatResponse(2L, 10L, "A2", "A", SeatType.RECLINER)
                )
        );

        when(seatService.createBulkSeatLayout(eq(10L), any(BulkSeatLayoutRequest.class), any(Authentication.class)))
                .thenReturn(res);

        mockMvc.perform(post("/api/screens/10/seats")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.generatedSeatCount", is(20)));
    }

    @Test
    @DisplayName("POST /api/screens/{id}/seats with invalid layout returns 400 Bad Request")
    void shouldReturn400OnInvalidSeatLayout() throws Exception {
        String adminToken = generateToken("admin@system.com", UserRole.ADMIN);

        BulkSeatLayoutRequest req = new BulkSeatLayoutRequest(
                List.of("A"), -5, SeatType.REGULAR, null
        );

        when(seatService.createBulkSeatLayout(eq(10L), any(BulkSeatLayoutRequest.class), any(Authentication.class)))
                .thenThrow(new IllegalArgumentException("Seats per row must be at least 1"));

        mockMvc.perform(post("/api/screens/10/seats")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("INVALID_ARGUMENT")))
                .andExpect(jsonPath("$.message", containsString("Seats per row must be at least 1")));
    }

    @Test
    @DisplayName("POST /api/screens/{id}/seats with duplicate seat numbers returns 409 Conflict")
    void shouldReturn409OnDuplicateSeatNumbers() throws Exception {
        String adminToken = generateToken("admin@system.com", UserRole.ADMIN);

        BulkSeatLayoutRequest req = new BulkSeatLayoutRequest(
                List.of("A", "A"), 10, SeatType.REGULAR, null
        );

        when(seatService.createBulkSeatLayout(eq(10L), any(BulkSeatLayoutRequest.class), any(Authentication.class)))
                .thenThrow(new DuplicateResourceException("Duplicate seat number 'A1' detected within layout request"));

        mockMvc.perform(post("/api/screens/10/seats")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.code", is("DUPLICATE_RESOURCE")))
                .andExpect(jsonPath("$.message", containsString("Duplicate seat number 'A1'")));
    }

    @Test
    @DisplayName("DELETE /api/screens/{id} blocked when active shows exist (409 Conflict)")
    void shouldBlockDeletingScreenWithActiveShows() throws Exception {
        String adminToken = generateToken("admin@system.com", UserRole.ADMIN);

        doThrow(new InvalidStateException("Cannot delete screen with active or scheduled shows. Please cancel or complete all active shows first."))
                .when(theatreService).deleteScreen(eq(10L), any(Authentication.class));

        mockMvc.perform(delete("/api/screens/10")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.code", is("INVALID_STATE")))
                .andExpect(jsonPath("$.message", containsString("Cannot delete screen with active or scheduled shows")));
    }

    @Test
    @DisplayName("DELETE /api/screens/{id} succeeds when no active shows")
    void shouldDeleteScreenSuccessfully() throws Exception {
        String adminToken = generateToken("admin@system.com", UserRole.ADMIN);

        doNothing().when(theatreService).deleteScreen(eq(10L), any(Authentication.class));

        mockMvc.perform(delete("/api/screens/10")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.message", containsString("Screen deleted successfully")));
    }

    @Test
    @DisplayName("GET /api/screens/{id}/seats returns layout publicly")
    void shouldGetSeatLayoutPublicly() throws Exception {
        SeatLayoutResponse res = new SeatLayoutResponse(
                10L, "Audi 1", 1L, "PVR Forum", 150, 2,
                List.of(
                        new SeatResponse(1L, 10L, "A1", "A", SeatType.REGULAR),
                        new SeatResponse(2L, 10L, "A2", "A", SeatType.REGULAR)
                )
        );

        when(seatService.getSeatLayoutByScreenId(10L)).thenReturn(res);

        mockMvc.perform(get("/api/screens/10/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.screenName", is("Audi 1")))
                .andExpect(jsonPath("$.data.seats", hasSize(2)));
    }
}
