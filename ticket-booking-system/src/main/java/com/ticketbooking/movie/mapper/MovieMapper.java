package com.ticketbooking.movie.mapper;

import com.ticketbooking.movie.dto.CreateMovieRequest;
import com.ticketbooking.movie.dto.MovieResponse;
import com.ticketbooking.movie.dto.UpdateMovieRequest;
import com.ticketbooking.movie.entity.Movie;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Mapper component converting between Movie entity and DTO representations.
 * Ensures the persistence model remains encapsulated within the module layer.
 */
@Component
public class MovieMapper {

    public Movie toEntity(CreateMovieRequest request) {
        if (request == null) {
            return null;
        }

        return Movie.builder()
                .title(request.title().trim())
                .description(request.description() != null ? request.description().trim() : null)
                .genre(formatGenres(request.genres()))
                .language(request.language().trim())
                .durationMinutes(request.durationMinutes())
                .releaseDate(request.releaseDate())
                .rating(request.rating() != null ? request.rating().trim() : null)
                .posterUrl(request.posterUrl() != null ? request.posterUrl().trim() : null)
                .isActive(true)
                .build();
    }

    public void updateEntity(Movie movie, UpdateMovieRequest request) {
        if (movie == null || request == null) {
            return;
        }

        movie.setTitle(request.title().trim());
        movie.setDescription(request.description() != null ? request.description().trim() : null);
        movie.setGenre(formatGenres(request.genres()));
        movie.setLanguage(request.language().trim());
        movie.setDurationMinutes(request.durationMinutes());
        movie.setReleaseDate(request.releaseDate());
        if (request.rating() != null) {
            movie.setRating(request.rating().trim());
        }
        if (request.posterUrl() != null) {
            movie.setPosterUrl(request.posterUrl().trim());
        }
        if (request.isActive() != null) {
            movie.setActive(request.isActive());
        }
    }

    public MovieResponse toResponse(Movie movie) {
        if (movie == null) {
            return null;
        }

        return new MovieResponse(
                movie.getId(),
                movie.getTitle(),
                movie.getDescription(),
                parseGenres(movie.getGenre()),
                movie.getLanguage(),
                movie.getDurationMinutes(),
                movie.getReleaseDate(),
                movie.getRating(),
                movie.getPosterUrl(),
                movie.isActive(),
                movie.getCreatedAt(),
                movie.getUpdatedAt()
        );
    }

    private String formatGenres(List<String> genres) {
        if (genres == null || genres.isEmpty()) {
            return null;
        }
        return String.join(", ", genres.stream()
                .filter(g -> g != null && !g.isBlank())
                .map(String::trim)
                .toList());
    }

    private List<String> parseGenres(String genre) {
        if (genre == null || genre.isBlank()) {
            return Collections.emptyList();
        }
        return Arrays.stream(genre.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
