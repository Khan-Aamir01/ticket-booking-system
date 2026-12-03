package com.ticketbooking.movie.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * Request payload for updating an existing movie record.
 */
public record UpdateMovieRequest(
        @NotBlank(message = "Movie title must not be blank")
        @Size(max = 500, message = "Movie title must not exceed 500 characters")
        String title,

        @Size(max = 4000, message = "Movie description must not exceed 4000 characters")
        String description,

        @Size(max = 20, message = "Genres list cannot exceed 20 items")
        List<@NotBlank(message = "Genre entry must not be blank") @Size(max = 50, message = "Genre must not exceed 50 characters") String> genres,

        @NotBlank(message = "Language must not be blank")
        @Size(max = 50, message = "Language must not exceed 50 characters")
        String language,

        @NotNull(message = "Movie duration in minutes is required")
        @Min(value = 1, message = "Movie duration must be at least 1 minute")
        @Max(value = 600, message = "Movie duration must not exceed 600 minutes")
        @JsonAlias({"duration", "durationMinutes"})
        Integer durationMinutes,

        @NotNull(message = "Release date is required")
        LocalDate releaseDate,

        @Size(max = 10, message = "Rating must not exceed 10 characters")
        String rating,

        @Size(max = 1000, message = "Poster URL must not exceed 1000 characters")
        String posterUrl,

        Boolean isActive
) {
}
