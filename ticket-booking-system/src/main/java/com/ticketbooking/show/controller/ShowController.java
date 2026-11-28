package com.ticketbooking.show.controller;

import com.ticketbooking.common.response.ApiResponse;
import com.ticketbooking.show.dto.CreateShowRequest;
import com.ticketbooking.show.dto.ShowResponse;
import com.ticketbooking.show.dto.ShowSeatResponse;
import com.ticketbooking.show.service.ShowService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * REST controller managing scheduled movie screenings.
 */
@RestController
@RequiredArgsConstructor
public class ShowController {

    private final ShowService showService;

    @PostMapping("/api/shows")
    @PreAuthorize("hasAnyRole('ADMIN', 'THEATRE_MANAGER')")
    public ResponseEntity<ApiResponse<ShowResponse>> createShow(
            @Valid @RequestBody CreateShowRequest request,
            Authentication authentication
    ) {
        ShowResponse response = showService.createShow(request, authentication);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Show scheduled successfully", response));
    }

    @GetMapping("/api/shows")
    public ResponseEntity<ApiResponse<List<ShowResponse>>> getShows(
            @RequestParam(required = false) Long movieId,
            @RequestParam(required = false) Long theatreId,
            @RequestParam(required = false) Long screenId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) String timeZone
    ) {
        List<ShowResponse> shows = showService.getShows(movieId, theatreId, screenId, date, timeZone);
        return ResponseEntity.ok(ApiResponse.success(shows));
    }

    @GetMapping("/api/shows/{id}")
    public ResponseEntity<ApiResponse<ShowResponse>> getShowById(
            @PathVariable Long id,
            @RequestParam(required = false) String timeZone
    ) {
        ShowResponse show = showService.getShowById(id, timeZone);
        return ResponseEntity.ok(ApiResponse.success(show));
    }

    @GetMapping("/api/shows/{showId}/seats")
    public ResponseEntity<ApiResponse<List<ShowSeatResponse>>> getShowSeats(
            @PathVariable Long showId
    ) {
        List<ShowSeatResponse> seats = showService.getShowSeats(showId);
        return ResponseEntity.ok(ApiResponse.success(seats));
    }

    @GetMapping("/api/movies/{movieId}/shows")
    public ResponseEntity<ApiResponse<List<ShowResponse>>> getShowsByMovie(
            @PathVariable Long movieId,
            @RequestParam(required = false) String timeZone
    ) {
        List<ShowResponse> shows = showService.getShowsByMovie(movieId, timeZone);
        return ResponseEntity.ok(ApiResponse.success(shows));
    }
}
