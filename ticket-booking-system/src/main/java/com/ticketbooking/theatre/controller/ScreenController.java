package com.ticketbooking.theatre.controller;

import com.ticketbooking.common.response.ApiResponse;
import com.ticketbooking.seat.dto.BulkSeatLayoutRequest;
import com.ticketbooking.seat.dto.SeatLayoutResponse;
import com.ticketbooking.seat.service.SeatService;
import com.ticketbooking.theatre.dto.ScreenResponse;
import com.ticketbooking.theatre.service.TheatreService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller managing screens and auditorium physical seat blueprints.
 */
@RestController
@RequestMapping("/api/screens")
@RequiredArgsConstructor
public class ScreenController {

    private final TheatreService theatreService;
    private final SeatService seatService;

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<ScreenResponse>> getScreenById(@PathVariable Long id) {
        ScreenResponse screen = theatreService.getScreenById(id);
        return ResponseEntity.ok(ApiResponse.success(screen));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'THEATRE_MANAGER')")
    public ResponseEntity<ApiResponse<Void>> deleteScreen(@PathVariable Long id, Authentication authentication) {
        theatreService.deleteScreen(id, authentication);
        return ResponseEntity.ok(ApiResponse.success("Screen deleted successfully", null));
    }

    @PostMapping("/{id}/seats")
    @PreAuthorize("hasAnyRole('ADMIN', 'THEATRE_MANAGER')")
    public ResponseEntity<ApiResponse<SeatLayoutResponse>> createBulkSeats(
            @PathVariable Long id,
            @Valid @RequestBody BulkSeatLayoutRequest request,
            Authentication authentication
    ) {
        SeatLayoutResponse layout = seatService.createBulkSeatLayout(id, request, authentication);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Seat layout created successfully", layout));
    }

    @GetMapping("/{id}/seats")
    public ResponseEntity<ApiResponse<SeatLayoutResponse>> getSeatLayout(@PathVariable Long id) {
        SeatLayoutResponse layout = seatService.getSeatLayoutByScreenId(id);
        return ResponseEntity.ok(ApiResponse.success(layout));
    }
}
