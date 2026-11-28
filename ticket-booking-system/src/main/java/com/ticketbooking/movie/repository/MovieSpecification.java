package com.ticketbooking.movie.repository;

import com.ticketbooking.movie.entity.Movie;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

/**
 * Specification builder providing dynamic JPA Criteria queries for movies.
 * Translates title search, language filtering, genre filtering, and active status into
 * parameter-bound SQL predicates.
 */
public class MovieSpecification {

    private MovieSpecification() {
        // Utility class
    }

    public static Specification<Movie> withFilters(String title, String language, String genre, Boolean includeInactive) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            // Title search: case-insensitive partial match
            if (title != null && !title.isBlank()) {
                String pattern = "%" + title.trim().toLowerCase() + "%";
                predicates.add(cb.like(cb.lower(root.get("title")), pattern));
            }

            // Language filter: case-insensitive exact match
            if (language != null && !language.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("language")), language.trim().toLowerCase()));
            }

            // Genre filter: case-insensitive partial match
            if (genre != null && !genre.isBlank()) {
                String pattern = "%" + genre.trim().toLowerCase() + "%";
                predicates.add(cb.like(cb.lower(root.get("genre")), pattern));
            }

            // Default to only active movies unless explicitly asked to include inactive
            if (includeInactive == null || !includeInactive) {
                predicates.add(cb.isTrue(root.get("isActive")));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
