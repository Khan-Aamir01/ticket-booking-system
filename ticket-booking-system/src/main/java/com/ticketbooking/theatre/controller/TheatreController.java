package com.ticketbooking.theatre.controller;

import com.ticketbooking.common.response.ApiResponse;
import com.ticketbooking.theatre.dto.CreateScreenRequest;
import com.ticketbooking.theatre.dto.CreateTheatreRequest;
import com.ticketbooking.theatre.dto.ScreenResponse;
import com.ticketbooking.theatre.dto.TheatreResponse;
import com.ticketbooking.theatre.service.TheatreService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST controller managing cinema venue resources.
 */
@RestController
@RequestMapping("/api/theatres")
@RequiredArgsConstructor
public class TheatreController {

    private final TheatreService theatreService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<TheatreResponse>> createTheatre(@Valid @RequestBody CreateTheatreRequest request) {
        TheatreResponse created = theatreService.createTheatre(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Theatre venue created successfully", created));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<TheatreResponse>>> getAllTheatres() {
        List<TheatreResponse> theatres = theatreService.getAllActiveTheatres();
        return ResponseEntity.ok(ApiResponse.success(theatres));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<TheatreResponse>> getTheatreById(@PathVariable Long id) {
        TheatreResponse theatre = theatreService.getTheatreById(id);
        return ResponseEntity.ok(ApiResponse.success(theatre));
    }

    @PostMapping("/{id}/screens")
    @PreAuthorize("hasAnyRole('ADMIN', 'THEATRE_MANAGER')")
    public ResponseEntity<ApiResponse<ScreenResponse>> createScreen(
            @PathVariable Long id,
            @Valid @RequestBody CreateScreenRequest request,
            Authentication authentication
    ) {
        ScreenResponse screen = theatreService.createScreen(id, request, authentication);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Screen created successfully", screen));
    }

    @GetMapping("/{id}/screens")
    public ResponseEntity<ApiResponse<List<ScreenResponse>>> getScreensByTheatre(@PathVariable Long id) {
        List<ScreenResponse> screens = theatreService.getScreensByTheatre(id);
        return ResponseEntity.ok(ApiResponse.success(screens));
    }
}
