package com.ticketbooking.movie.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.auth.service.CustomUserDetailsService;
import com.ticketbooking.auth.service.JwtService;
import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.response.PageResponse;
import com.ticketbooking.config.CustomAccessDeniedHandler;
import com.ticketbooking.config.JwtAuthenticationEntryPoint;
import com.ticketbooking.config.JwtAuthenticationFilter;
import com.ticketbooking.config.SecurityConfig;
import com.ticketbooking.movie.dto.CreateMovieRequest;
import com.ticketbooking.movie.dto.MovieResponse;
import com.ticketbooking.movie.dto.UpdateMovieRequest;
import com.ticketbooking.movie.service.MovieService;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MovieController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        JwtService.class
})
class MovieControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @MockBean
    private MovieService movieService;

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
    @DisplayName("POST /api/movies with invalid input must return 400 Bad Request with field errors")
    void shouldReturn400OnInvalidMovieInput() throws Exception {
        String adminToken = generateToken("admin@test.com", UserRole.ADMIN);

        // Blank title, negative duration, missing release date, blank language
        CreateMovieRequest invalidRequest = new CreateMovieRequest(
                "",
                "Valid description",
                List.of("Action"),
                "   ",
                -10,
                null,
                "UA",
                null
        );

        mockMvc.perform(post("/api/movies")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")))
                .andExpect(jsonPath("$.fieldErrors.title").exists())
                .andExpect(jsonPath("$.fieldErrors.durationMinutes").exists())
                .andExpect(jsonPath("$.fieldErrors.releaseDate").exists())
                .andExpect(jsonPath("$.fieldErrors.language").exists());
    }

    @Test
    @DisplayName("POST /api/movies with duplicate movie must return 409 Conflict")
    void shouldReturn409OnDuplicateMovie() throws Exception {
        String adminToken = generateToken("admin@test.com", UserRole.ADMIN);

        CreateMovieRequest request = new CreateMovieRequest(
                "Dune: Part Two",
                "Spice war",
                List.of("Sci-Fi"),
                "English",
                166,
                LocalDate.of(2024, 3, 1),
                "UA",
                null
        );

        when(movieService.createMovie(any(CreateMovieRequest.class)))
                .thenThrow(new DuplicateResourceException("Movie", "title, language, and release date", "Dune: Part Two (English, 2024-03-01)"));

        mockMvc.perform(post("/api/movies")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.code", is("DUPLICATE_RESOURCE")))
                .andExpect(jsonPath("$.message", containsString("Dune: Part Two")));
    }

    @Test
    @DisplayName("POST /api/movies by non-admin (CUSTOMER) must return 403 Forbidden")
    void shouldReturn403WhenCustomerAttemptsToWriteMovie() throws Exception {
        String customerToken = generateToken("customer@test.com", UserRole.CUSTOMER);

        CreateMovieRequest request = new CreateMovieRequest(
                "Avatar 3",
                "Pandora continues",
                List.of("Action"),
                "English",
                190,
                LocalDate.of(2025, 12, 19),
                "UA",
                null
        );

        mockMvc.perform(post("/api/movies")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
    }

    @Test
    @DisplayName("POST /api/movies without authentication must return 401 Unauthorized")
    void shouldReturn401WhenAnonymousAttemptsToWriteMovie() throws Exception {
        CreateMovieRequest request = new CreateMovieRequest(
                "Avatar 3",
                "Pandora continues",
                List.of("Action"),
                "English",
                190,
                LocalDate.of(2025, 12, 19),
                "UA",
                null
        );

        mockMvc.perform(post("/api/movies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));
    }

    @Test
    @DisplayName("POST /api/movies by ADMIN must return 201 Created with MovieResponse")
    void shouldCreateMovieSuccessfullyWhenAdmin() throws Exception {
        String adminToken = generateToken("admin@test.com", UserRole.ADMIN);

        LocalDate releaseDate = LocalDate.of(2026, 5, 1);
        CreateMovieRequest request = new CreateMovieRequest(
                "Oppenheimer",
                "Biographical thriller",
                List.of("Biography", "Drama"),
                "English",
                180,
                releaseDate,
                "A",
                "https://posters.com/oppenheimer.jpg"
        );

        MovieResponse mockResponse = new MovieResponse(
                1L,
                "Oppenheimer",
                "Biographical thriller",
                List.of("Biography", "Drama"),
                "English",
                180,
                releaseDate,
                "A",
                "https://posters.com/oppenheimer.jpg",
                true,
                Instant.now(),
                Instant.now()
        );

        when(movieService.createMovie(any(CreateMovieRequest.class))).thenReturn(mockResponse);

        mockMvc.perform(post("/api/movies")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.id", is(1)))
                .andExpect(jsonPath("$.data.title", is("Oppenheimer")))
                .andExpect(jsonPath("$.data.genres", hasItem("Biography")));
    }

    @Test
    @DisplayName("GET /api/movies with pagination and sorting should return 200 OK without authentication")
    void shouldReturnPaginatedMoviesPublicly() throws Exception {
        MovieResponse movie = new MovieResponse(
                10L,
                "The Matrix",
                "Simulation",
                List.of("Sci-Fi", "Action"),
                "English",
                136,
                LocalDate.of(1999, 3, 31),
                "A",
                null,
                true,
                Instant.now(),
                Instant.now()
        );

        PageResponse<MovieResponse> pageResponse = PageResponse.from(
                new PageImpl<>(List.of(movie), PageRequest.of(0, 10, Sort.by("releaseDate").descending()), 1)
        );

        when(movieService.searchMovies(eq("Matrix"), eq("English"), eq("Sci-Fi"), any(Pageable.class)))
                .thenReturn(pageResponse);

        mockMvc.perform(get("/api/movies")
                        .param("title", "Matrix")
                        .param("language", "English")
                        .param("genre", "Sci-Fi")
                        .param("page", "0")
                        .param("size", "10")
                        .param("sort", "releaseDate,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.pageNumber", is(0)))
                .andExpect(jsonPath("$.data.pageSize", is(10)))
                .andExpect(jsonPath("$.data.totalElements", is(1)))
                .andExpect(jsonPath("$.data.content[0].title", is("The Matrix")));
    }

    @Test
    @DisplayName("GET /api/movies with unwhitelisted sort field must return 400 Bad Request")
    void shouldReturn400OnUnwhitelistedSortField() throws Exception {
        when(movieService.searchMovies(any(), any(), any(), any(Pageable.class)))
                .thenThrow(new IllegalArgumentException("Invalid sort field 'unauthorizedColumn'. Whitelisted sort fields are: [id, title, durationMinutes, releaseDate, language, createdAt]"));

        mockMvc.perform(get("/api/movies")
                        .param("sort", "unauthorizedColumn,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("INVALID_ARGUMENT")))
                .andExpect(jsonPath("$.message", containsString("Invalid sort field 'unauthorizedColumn'")));
    }

    @Test
    @DisplayName("GET /api/movies/{movieId} returns 200 OK publicly")
    void shouldGetMovieByIdPublicly() throws Exception {
        MovieResponse movie = new MovieResponse(
                5L,
                "Interstellar",
                "Wormhole",
                List.of("Sci-Fi"),
                "English",
                169,
                LocalDate.of(2014, 11, 7),
                "UA",
                null,
                true,
                Instant.now(),
                Instant.now()
        );

        when(movieService.getMovieById(5L)).thenReturn(movie);

        mockMvc.perform(get("/api/movies/5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.id", is(5)))
                .andExpect(jsonPath("$.data.title", is("Interstellar")));
    }

    @Test
    @DisplayName("GET /api/movies/{movieId} with non-existent ID returns 404 Not Found")
    void shouldReturn404WhenMovieNotFound() throws Exception {
        when(movieService.getMovieById(999L))
                .thenThrow(new ResourceNotFoundException("Movie", 999L));

        mockMvc.perform(get("/api/movies/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")));
    }

    @Test
    @DisplayName("PUT /api/movies/{movieId} by non-admin returns 403 Forbidden")
    void shouldReturn403WhenCustomerAttemptsToUpdateMovie() throws Exception {
        String customerToken = generateToken("customer@test.com", UserRole.CUSTOMER);

        UpdateMovieRequest updateRequest = new UpdateMovieRequest(
                "Updated Title",
                "Desc",
                List.of("Action"),
                "English",
                120,
                LocalDate.of(2025, 1, 1),
                "U",
                null,
                true
        );

        mockMvc.perform(put("/api/movies/1")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
    }

    @Test
    @DisplayName("PUT /api/movies/{movieId} by ADMIN returns 200 OK")
    void shouldUpdateMovieSuccessfullyWhenAdmin() throws Exception {
        String adminToken = generateToken("admin@test.com", UserRole.ADMIN);

        LocalDate releaseDate = LocalDate.of(2025, 1, 1);
        UpdateMovieRequest updateRequest = new UpdateMovieRequest(
                "Updated Title",
                "New Description",
                List.of("Action", "Thriller"),
                "Hindi",
                135,
                releaseDate,
                "UA",
                null,
                true
        );

        MovieResponse response = new MovieResponse(
                1L,
                "Updated Title",
                "New Description",
                List.of("Action", "Thriller"),
                "Hindi",
                135,
                releaseDate,
                "UA",
                null,
                true,
                Instant.now(),
                Instant.now()
        );

        when(movieService.updateMovie(eq(1L), any(UpdateMovieRequest.class))).thenReturn(response);

        mockMvc.perform(put("/api/movies/1")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data.title", is("Updated Title")))
                .andExpect(jsonPath("$.data.language", is("Hindi")));
    }

    @Test
    @DisplayName("DELETE /api/movies/{movieId} by non-admin returns 403 Forbidden")
    void shouldReturn403WhenCustomerAttemptsToDeleteMovie() throws Exception {
        String customerToken = generateToken("customer@test.com", UserRole.CUSTOMER);

        mockMvc.perform(delete("/api/movies/1")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("ACCESS_DENIED")));
    }

    @Test
    @DisplayName("DELETE /api/movies/{movieId} by ADMIN returns 200 OK")
    void shouldDeleteMovieSuccessfullyWhenAdmin() throws Exception {
        String adminToken = generateToken("admin@test.com", UserRole.ADMIN);

        mockMvc.perform(delete("/api/movies/1")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.message", containsString("Movie deleted successfully")));
    }
}
