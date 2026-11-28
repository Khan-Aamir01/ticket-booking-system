package com.ticketbooking.show.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.auth.service.CustomUserDetailsService;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.config.CustomAccessDeniedHandler;
import com.ticketbooking.config.JwtAuthenticationEntryPoint;
import com.ticketbooking.config.JwtAuthenticationFilter;
import com.ticketbooking.config.SecurityConfig;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.dto.CreateShowRequest;
import com.ticketbooking.show.dto.ShowResponse;
import com.ticketbooking.show.dto.ShowSeatResponse;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.service.ShowService;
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
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ShowController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        JwtService.class
})
class ShowControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @MockBean
    private ShowService showService;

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
    @DisplayName("POST /api/shows by ADMIN schedules show successfully (201 Created)")
    void shouldAllowAdminToScheduleShow() throws Exception {
        String adminToken = generateToken("admin@cinema.com", UserRole.ADMIN);
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES);
        Instant endTime = startTime.plus(180, ChronoUnit.MINUTES);

        CreateShowRequest request = new CreateShowRequest(
                1L, 10L, startTime, endTime, 20, new BigDecimal("250.00"),
                Map.of(SeatType.REGULAR, new BigDecimal("250.00"), SeatType.RECLINER, new BigDecimal("450.00")),
                "Asia/Kolkata"
        );

        ShowResponse response = new ShowResponse(
                50L, 1L, "Oppenheimer", 180, null, 10L, "Screen 1", "IMAX",
                100L, "PVR IMAX", "Bangalore", startTime, endTime,
                "2026-11-20 18:00:00 IST", "2026-11-20 21:00:00 IST",
                new BigDecimal("250.00"), 150, 150, ShowStatus.SCHEDULED,
                Map.of(SeatType.REGULAR, new BigDecimal("250.00")),
                Instant.now(), Instant.now()
        );

        when(showService.createShow(any(CreateShowRequest.class), any(Authentication.class)))
                .thenReturn(response);

        mockMvc.perform(post("/api/shows")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.id", is(50)))
                .andExpect(jsonPath("$.data.movieTitle", is("Oppenheimer")))
                .andExpect(jsonPath("$.data.screenName", is("Screen 1")));
    }

    @Test
    @DisplayName("POST /api/shows with overlapping show returns 409 Conflict")
    void shouldReturn409OnOverlappingShow() throws Exception {
        String adminToken = generateToken("admin@cinema.com", UserRole.ADMIN);
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES);

        CreateShowRequest request = new CreateShowRequest(
                1L, 10L, startTime, null, 20, new BigDecimal("250.00"), null, null
        );

        when(showService.createShow(any(CreateShowRequest.class), any(Authentication.class)))
                .thenThrow(new InvalidStateException("Screen 'Screen 1' already has an overlapping show scheduled during the requested time window"));

        mockMvc.perform(post("/api/shows")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.code", is("INVALID_STATE")))
                .andExpect(jsonPath("$.message", containsString("already has an overlapping show scheduled")));
    }

    @Test
    @DisplayName("POST /api/shows with start time in the past returns 400 Bad Request")
    void shouldReturn400OnStartTimeInPast() throws Exception {
        String adminToken = generateToken("admin@cinema.com", UserRole.ADMIN);
        Instant pastTime = Instant.now().minus(1, ChronoUnit.HOURS);

        CreateShowRequest request = new CreateShowRequest(
                1L, 10L, pastTime, null, 20, new BigDecimal("250.00"), null, null
        );

        when(showService.createShow(any(CreateShowRequest.class), any(Authentication.class)))
                .thenThrow(new IllegalArgumentException("Show start time cannot be in the past: " + pastTime));

        mockMvc.perform(post("/api/shows")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("INVALID_ARGUMENT")))
                .andExpect(jsonPath("$.message", containsString("Show start time cannot be in the past")));
    }

    @Test
    @DisplayName("POST /api/shows by unassigned manager returns 403 Forbidden")
    void shouldReturn403WhenManagerUnassignedToTheatre() throws Exception {
        String managerToken = generateToken("other.manager@cinema.com", UserRole.THEATRE_MANAGER);
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);

        CreateShowRequest request = new CreateShowRequest(
                1L, 10L, startTime, null, 20, new BigDecimal("250.00"), null, null
        );

        when(showService.createShow(any(CreateShowRequest.class), any(Authentication.class)))
                .thenThrow(new AccessDeniedException("Access Denied: You are not the assigned manager for theatre 'PVR IMAX'"));

        mockMvc.perform(post("/api/shows")
                        .header("Authorization", "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")))
                .andExpect(jsonPath("$.message", containsString("You are not the assigned manager")));
    }

    @Test
    @DisplayName("POST /api/shows without token returns 401 Unauthorized")
    void shouldReturn401WhenAnonymousAttemptsToScheduleShow() throws Exception {
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);

        CreateShowRequest request = new CreateShowRequest(
                1L, 10L, startTime, null, 20, new BigDecimal("250.00"), null, null
        );

        mockMvc.perform(post("/api/shows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));
    }

    @Test
    @DisplayName("GET /api/shows returns list of shows publicly")
    void shouldGetShowsPublicly() throws Exception {
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);
        ShowResponse response = new ShowResponse(
                1L, 5L, "Dune 2", 166, null, 10L, "Audi 1", "IMAX",
                100L, "INOX", "Mumbai", startTime, startTime.plus(180, ChronoUnit.MINUTES),
                "2026-11-20 18:00:00 UTC", "2026-11-20 21:00:00 UTC",
                new BigDecimal("200.00"), 120, 120, ShowStatus.SCHEDULED,
                Map.of(SeatType.REGULAR, new BigDecimal("200.00")),
                Instant.now(), Instant.now()
        );

        when(showService.getShows(any(), any(), any(), any(), any()))
                .thenReturn(List.of(response));

        mockMvc.perform(get("/api/shows")
                        .param("movieId", "5")
                        .param("timeZone", "UTC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].movieTitle", is("Dune 2")));
    }

    @Test
    @DisplayName("GET /api/shows/{id} returns show details publicly")
    void shouldGetShowByIdPublicly() throws Exception {
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);
        ShowResponse response = new ShowResponse(
                101L, 5L, "Dune 2", 166, null, 10L, "Audi 1", "IMAX",
                100L, "INOX", "Mumbai", startTime, startTime.plus(180, ChronoUnit.MINUTES),
                "2026-11-20 18:00:00 UTC", "2026-11-20 21:00:00 UTC",
                new BigDecimal("200.00"), 120, 120, ShowStatus.SCHEDULED,
                Map.of(SeatType.REGULAR, new BigDecimal("200.00")),
                Instant.now(), Instant.now()
        );

        when(showService.getShowById(eq(101L), any())).thenReturn(response);

        mockMvc.perform(get("/api/shows/101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.id", is(101)))
                .andExpect(jsonPath("$.data.movieTitle", is("Dune 2")));
    }

    @Test
    @DisplayName("GET /api/movies/{id}/shows returns upcoming shows for movie publicly")
    void shouldGetShowsByMoviePublicly() throws Exception {
        Instant startTime = Instant.now().plus(2, ChronoUnit.HOURS);
        ShowResponse response = new ShowResponse(
                202L, 7L, "Avatar 3", 192, null, 15L, "Audi 2", "DOLBY",
                101L, "Cinepolis", "Delhi", startTime, startTime.plus(210, ChronoUnit.MINUTES),
                "2026-11-20 18:00:00 UTC", "2026-11-20 21:30:00 UTC",
                new BigDecimal("300.00"), 200, 200, ShowStatus.SCHEDULED,
                Map.of(SeatType.REGULAR, new BigDecimal("300.00")),
                Instant.now(), Instant.now()
        );

        when(showService.getShowsByMovie(eq(7L), any())).thenReturn(List.of(response));

        mockMvc.perform(get("/api/movies/7/shows"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].movieTitle", is("Avatar 3")));
    }

    @Test
    @DisplayName("GET /api/shows/{showId}/seats returns show seats layout publicly (200 OK)")
    void shouldGetShowSeatsPublicly() throws Exception {
        Long showId = 50L;
        List<ShowSeatResponse> mockSeats = List.of(
                new ShowSeatResponse(1L, 10L, "A1", "A", SeatType.REGULAR, new BigDecimal("250.00"), ShowSeatStatus.AVAILABLE),
                new ShowSeatResponse(2L, 11L, "A2", "A", SeatType.REGULAR, new BigDecimal("250.00"), ShowSeatStatus.AVAILABLE),
                new ShowSeatResponse(3L, 12L, "B1", "B", SeatType.RECLINER, new BigDecimal("450.00"), ShowSeatStatus.HELD),
                new ShowSeatResponse(4L, 13L, "B2", "B", SeatType.RECLINER, new BigDecimal("450.00"), ShowSeatStatus.BOOKED)
        );

        when(showService.getShowSeats(showId)).thenReturn(mockSeats);

        mockMvc.perform(get("/api/shows/50/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data", hasSize(4)))
                .andExpect(jsonPath("$.data[0].seatNumber", is("A1")))
                .andExpect(jsonPath("$.data[0].category", is("REGULAR")))
                .andExpect(jsonPath("$.data[0].price", is(250.00)))
                .andExpect(jsonPath("$.data[0].status", is("AVAILABLE")))
                .andExpect(jsonPath("$.data[2].seatNumber", is("B1")))
                .andExpect(jsonPath("$.data[2].category", is("RECLINER")))
                .andExpect(jsonPath("$.data[2].status", is("HELD")))
                .andExpect(jsonPath("$.data[3].seatNumber", is("B2")))
                .andExpect(jsonPath("$.data[3].status", is("BOOKED")));
    }

    @Test
    @DisplayName("GET /api/shows/{showId}/seats returns 404 when show does not exist")
    void shouldReturn404WhenShowDoesNotExistForSeats() throws Exception {
        when(showService.getShowSeats(999L))
                .thenThrow(new ResourceNotFoundException("Show", 999L));

        mockMvc.perform(get("/api/shows/999/seats"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")))
                .andExpect(jsonPath("$.message", containsString("Show with identifier '999' was not found")));
    }
}
