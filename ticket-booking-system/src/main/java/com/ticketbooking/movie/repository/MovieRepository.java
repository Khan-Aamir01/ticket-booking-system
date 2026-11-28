package com.ticketbooking.movie.repository;

import com.ticketbooking.movie.entity.Movie;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Spring Data JPA repository for Movie entities with specification support for dynamic queries.
 */
@Repository
public interface MovieRepository extends JpaRepository<Movie, Long>, JpaSpecificationExecutor<Movie> {

    Optional<Movie> findByIdAndIsActiveTrue(Long id);

    boolean existsByTitleIgnoreCaseAndLanguageIgnoreCaseAndReleaseDate(
            String title,
            String language,
            LocalDate releaseDate
    );

    boolean existsByTitleIgnoreCaseAndLanguageIgnoreCaseAndReleaseDateAndIdNot(
            String title,
            String language,
            LocalDate releaseDate,
            Long id
    );
}
