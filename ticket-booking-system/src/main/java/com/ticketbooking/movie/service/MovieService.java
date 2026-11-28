package com.ticketbooking.movie.service;

import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.response.PageResponse;
import com.ticketbooking.movie.dto.CreateMovieRequest;
import com.ticketbooking.movie.dto.MovieResponse;
import com.ticketbooking.movie.dto.UpdateMovieRequest;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.mapper.MovieMapper;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.movie.repository.MovieSpecification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

/**
 * Service managing movie catalog lifecycle, searching, filtering, and sort field whitelisting.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MovieService {

    /**
     * Whitelist of allowable sort fields to prevent SQL injection or unindexed table scans.
     */
    public static final Set<String> WHITELISTED_SORT_FIELDS = Set.of(
            "id",
            "title",
            "durationMinutes",
            "releaseDate",
            "language",
            "createdAt"
    );

    private final MovieRepository movieRepository;
    private final MovieMapper movieMapper;

    @Transactional
    public MovieResponse createMovie(CreateMovieRequest request) {
        String trimmedTitle = request.title().trim();
        String trimmedLanguage = request.language().trim();

        if (movieRepository.existsByTitleIgnoreCaseAndLanguageIgnoreCaseAndReleaseDate(
                trimmedTitle, trimmedLanguage, request.releaseDate())) {
            throw new DuplicateResourceException(
                    "Movie",
                    "title, language, and release date",
                    trimmedTitle + " (" + trimmedLanguage + ", " + request.releaseDate() + ")"
            );
        }

        Movie movie = movieMapper.toEntity(request);
        Movie savedMovie = movieRepository.save(movie);
        log.info("Created new movie with id: {} - '{}' ({})", savedMovie.getId(), savedMovie.getTitle(), savedMovie.getLanguage());

        return movieMapper.toResponse(savedMovie);
    }

    @Transactional(readOnly = true)
    public MovieResponse getMovieById(Long id) {
        Movie movie = movieRepository.findByIdAndIsActiveTrue(id)
                .orElseThrow(() -> new ResourceNotFoundException("Movie", id));
        return movieMapper.toResponse(movie);
    }

    @Transactional(readOnly = true)
    public PageResponse<MovieResponse> searchMovies(String title, String language, String genre, Pageable pageable) {
        validateSort(pageable.getSort());

        Specification<Movie> spec = MovieSpecification.withFilters(title, language, genre, false);
        Page<Movie> moviePage = movieRepository.findAll(spec, pageable);

        Page<MovieResponse> dtoPage = moviePage.map(movieMapper::toResponse);
        return PageResponse.from(dtoPage);
    }

    @Transactional
    public MovieResponse updateMovie(Long id, UpdateMovieRequest request) {
        Movie movie = movieRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Movie", id));

        String trimmedTitle = request.title().trim();
        String trimmedLanguage = request.language().trim();

        if (movieRepository.existsByTitleIgnoreCaseAndLanguageIgnoreCaseAndReleaseDateAndIdNot(
                trimmedTitle, trimmedLanguage, request.releaseDate(), id)) {
            throw new DuplicateResourceException(
                    "Movie",
                    "title, language, and release date",
                    trimmedTitle + " (" + trimmedLanguage + ", " + request.releaseDate() + ")"
            );
        }

        movieMapper.updateEntity(movie, request);
        Movie updatedMovie = movieRepository.save(movie);
        log.info("Updated movie with id: {} - '{}'", updatedMovie.getId(), updatedMovie.getTitle());

        return movieMapper.toResponse(updatedMovie);
    }

    @Transactional
    public void deleteMovie(Long id) {
        Movie movie = movieRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Movie", id));

        // Soft delete: keep row in database for referential integrity with scheduled shows/bookings
        movie.setActive(false);
        movieRepository.save(movie);
        log.info("Soft-deleted movie with id: {} - '{}'", id, movie.getTitle());
    }

    /**
     * Validates that all requested sort fields exist in the whitelist.
     * Throws IllegalArgumentException if an unapproved sort property is encountered.
     */
    public void validateSort(Sort sort) {
        if (sort == null || sort.isUnsorted()) {
            return;
        }

        for (Sort.Order order : sort) {
            String property = order.getProperty();
            if (!WHITELISTED_SORT_FIELDS.contains(property)) {
                log.warn("Rejected unauthorized sort property: '{}'", property);
                throw new IllegalArgumentException(
                        "Invalid sort field '%s'. Whitelisted sort fields are: %s"
                                .formatted(property, WHITELISTED_SORT_FIELDS)
                );
            }
        }
    }
}
