package com.ticketbooking.movie.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Clean data transfer object representing a movie returned to clients.
 * Entities are never exposed outside the service boundary.
 */
public record MovieResponse(
        Long id,
        String title,
        String description,
        List<String> genres,
        String language,
        Integer durationMinutes,
        LocalDate releaseDate,
        String rating,
        String posterUrl,
        boolean isActive,
        Instant createdAt,
        Instant updatedAt
) {
}
