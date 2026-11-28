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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MovieServiceUnitTest {

    @Mock
    private MovieRepository movieRepository;

    @Spy
    private MovieMapper movieMapper = new MovieMapper();

    private MovieService movieService;

    @BeforeEach
    void setUp() {
        movieService = new MovieService(movieRepository, movieMapper);
    }

    @Test
    @DisplayName("Should create movie successfully when no duplicate exists")
    void shouldCreateMovieSuccessfully() {
        LocalDate releaseDate = LocalDate.of(2026, 7, 15);
        CreateMovieRequest request = new CreateMovieRequest(
                "Inception 2",
                "A deeper dream",
                List.of("Action", "Sci-Fi"),
                "English",
                148,
                releaseDate,
                "UA",
                "https://images.com/inception2.jpg"
        );

        when(movieRepository.existsByTitleIgnoreCaseAndLanguageIgnoreCaseAndReleaseDate(
                "Inception 2", "English", releaseDate)).thenReturn(false);

        when(movieRepository.save(any(Movie.class))).thenAnswer(invocation -> {
            Movie m = invocation.getArgument(0);
            ReflectionTestUtils.setField(m, "id", 101L);
            return m;
        });

        MovieResponse response = movieService.createMovie(request);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(101L);
        assertThat(response.title()).isEqualTo("Inception 2");
        assertThat(response.genres()).containsExactly("Action", "Sci-Fi");
        assertThat(response.durationMinutes()).isEqualTo(148);
        assertThat(response.isActive()).isTrue();

        verify(movieRepository).save(any(Movie.class));
    }

    @Test
    @DisplayName("Should throw DuplicateResourceException on duplicate movie creation")
    void shouldThrowDuplicateResourceExceptionWhenMovieAlreadyExists() {
        LocalDate releaseDate = LocalDate.of(2026, 7, 15);
        CreateMovieRequest request = new CreateMovieRequest(
                "Inception 2",
                "A deeper dream",
                List.of("Action"),
                "English",
                148,
                releaseDate,
                "UA",
                null
        );

        when(movieRepository.existsByTitleIgnoreCaseAndLanguageIgnoreCaseAndReleaseDate(
                "Inception 2", "English", releaseDate)).thenReturn(true);

        assertThatThrownBy(() -> movieService.createMovie(request))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("Inception 2")
                .hasMessageContaining("English");

        verify(movieRepository, never()).save(any(Movie.class));
    }

    @Test
    @DisplayName("Should throw ResourceNotFoundException when movie does not exist")
    void shouldThrowResourceNotFoundExceptionWhenMovieNotFound() {
        when(movieRepository.findByIdAndIsActiveTrue(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> movieService.getMovieById(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("999");
    }

    @Test
    @DisplayName("Should throw DuplicateResourceException when updating to conflicting existing movie")
    void shouldThrowDuplicateResourceExceptionOnConflictingUpdate() {
        LocalDate releaseDate = LocalDate.of(2026, 12, 25);
        Movie existingMovie = Movie.builder()
                .title("Original Title")
                .language("English")
                .durationMinutes(120)
                .releaseDate(releaseDate)
                .isActive(true)
                .build();
        ReflectionTestUtils.setField(existingMovie, "id", 1L);

        when(movieRepository.findById(1L)).thenReturn(Optional.of(existingMovie));
        when(movieRepository.existsByTitleIgnoreCaseAndLanguageIgnoreCaseAndReleaseDateAndIdNot(
                "Existing Other Title", "English", releaseDate, 1L)).thenReturn(true);

        UpdateMovieRequest updateRequest = new UpdateMovieRequest(
                "Existing Other Title",
                "Desc",
                List.of("Drama"),
                "English",
                125,
                releaseDate,
                "A",
                null,
                true
        );

        assertThatThrownBy(() -> movieService.updateMovie(1L, updateRequest))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("Existing Other Title");

        verify(movieRepository, never()).save(any(Movie.class));
    }

    @Test
    @DisplayName("Should perform soft delete by setting isActive to false")
    void shouldSoftDeleteMovie() {
        Movie movie = Movie.builder()
                .title("To Be Deleted")
                .language("Hindi")
                .durationMinutes(130)
                .isActive(true)
                .build();
        ReflectionTestUtils.setField(movie, "id", 5L);

        when(movieRepository.findById(5L)).thenReturn(Optional.of(movie));

        movieService.deleteMovie(5L);

        ArgumentCaptor<Movie> captor = ArgumentCaptor.forClass(Movie.class);
        verify(movieRepository).save(captor.capture());
        assertThat(captor.getValue().isActive()).isFalse();
    }

    @Test
    @DisplayName("Should reject unwhitelisted sort fields with IllegalArgumentException")
    void shouldRejectUnwhitelistedSortField() {
        Sort invalidSort = Sort.by(Sort.Direction.DESC, "unapprovedField");

        assertThatThrownBy(() -> movieService.validateSort(invalidSort))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid sort field 'unapprovedField'")
                .hasMessageContaining("durationMinutes");
    }

    @Test
    @DisplayName("Should allow whitelisted sort fields")
    void shouldAllowWhitelistedSortFields() {
        Sort validSort = Sort.by(Sort.Order.asc("title"), Sort.Order.desc("releaseDate"));
        // Should execute cleanly without exception
        movieService.validateSort(validSort);
    }

    @Test
    @DisplayName("Should search movies and return mapped PageResponse")
    @SuppressWarnings("unchecked")
    void shouldSearchMoviesWithPagination() {
        Pageable pageable = PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "releaseDate"));

        Movie movie = Movie.builder()
                .title("Interstellar")
                .genre("Sci-Fi, Adventure")
                .language("English")
                .durationMinutes(169)
                .releaseDate(LocalDate.of(2014, 11, 7))
                .isActive(true)
                .build();
        ReflectionTestUtils.setField(movie, "id", 10L);

        Page<Movie> moviePage = new PageImpl<>(List.of(movie), pageable, 1);
        when(movieRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(moviePage);

        PageResponse<MovieResponse> result = movieService.searchMovies("Inter", "English", "Sci-Fi", pageable);

        assertThat(result).isNotNull();
        assertThat(result.totalElements()).isEqualTo(1);
        assertThat(result.totalPages()).isEqualTo(1);
        assertThat(result.content()).hasSize(1);
        assertThat(result.content().get(0).title()).isEqualTo("Interstellar");
        assertThat(result.content().get(0).genres()).containsExactly("Sci-Fi", "Adventure");
    }
}
