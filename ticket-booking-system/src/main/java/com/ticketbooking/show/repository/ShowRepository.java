package com.ticketbooking.show.repository;

import com.ticketbooking.show.dto.ShowMovieSummaryDto;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA repository for Show entities.
 */
@Repository
public interface ShowRepository extends JpaRepository<Show, Long> {

    boolean existsByScreenIdAndStatus(Long screenId, ShowStatus status);

    boolean existsByScreenIdAndStatusIn(Long screenId, Collection<ShowStatus> statuses);

    boolean existsByScreenIdAndEndTimeAfter(Long screenId, Instant cutoffTime);

    /**
     * Mathematical interval collision check:
     * Two intervals [S1, E1) and [S2, E2) collide if and only if S1 < E2 AND E1 > S2.
     */
    @Query("""
        SELECT COUNT(s) > 0 FROM Show s
        WHERE s.screen.id = :screenId
          AND s.status = :status
          AND s.showTime < :newEndTime
          AND s.endTime > :newStartTime
    """)
    boolean hasOverlappingShows(
            @Param("screenId") Long screenId,
            @Param("status") ShowStatus status,
            @Param("newStartTime") Instant newStartTime,
            @Param("newEndTime") Instant newEndTime
    );

    @Query("""
        SELECT s FROM Show s
        JOIN FETCH s.movie m
        JOIN FETCH s.screen sc
        JOIN FETCH sc.theatre t
        WHERE s.id = :id
    """)
    Optional<Show> findByIdWithDetails(@Param("id") Long id);

    @Query("""
        SELECT s FROM Show s
        JOIN FETCH s.movie m
        JOIN FETCH s.screen sc
        JOIN FETCH sc.theatre t
        WHERE (:movieId IS NULL OR m.id = :movieId)
          AND (:theatreId IS NULL OR t.id = :theatreId)
          AND (:screenId IS NULL OR sc.id = :screenId)
          AND (:status IS NULL OR s.status = :status)
          AND (:fromTime IS NULL OR s.showTime >= :fromTime)
          AND (:toTime IS NULL OR s.showTime <= :toTime)
        ORDER BY s.showTime ASC
    """)
    List<Show> searchShows(
            @Param("movieId") Long movieId,
            @Param("theatreId") Long theatreId,
            @Param("screenId") Long screenId,
            @Param("status") ShowStatus status,
            @Param("fromTime") Instant fromTime,
            @Param("toTime") Instant toTime
    );

    @Query("""
        SELECT s FROM Show s
        JOIN FETCH s.movie m
        JOIN FETCH s.screen sc
        JOIN FETCH sc.theatre t
        WHERE m.id = :movieId
          AND s.status = 'SCHEDULED'
          AND s.showTime >= :fromTime
        ORDER BY s.showTime ASC
    """)
    List<Show> findUpcomingShowsByMovie(
            @Param("movieId") Long movieId,
            @Param("fromTime") Instant fromTime
    );

    /**
     * Atomically decrements available seats on a show directly in database
     * avoiding optimistic lock conflicts on concurrent seat holds.
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query("""
        UPDATE Show s
        SET s.availableSeats = CASE WHEN s.availableSeats >= :count THEN s.availableSeats - :count ELSE 0 END
        WHERE s.id = :showId
    """)
    int decrementAvailableSeats(@Param("showId") Long showId, @Param("count") int count);

    /**
     * Atomically restores available seat count when a booking is cancelled and seats return to AVAILABLE.
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query("""
        UPDATE Show s
        SET s.availableSeats = s.availableSeats + :count
        WHERE s.id = :showId
    """)
    int incrementAvailableSeats(@Param("showId") Long showId, @Param("count") int count);

    // =========================================================================
    // Task 28: Fetch Strategy Comparison Methods (Lazy N+1 vs JOIN FETCH vs EntityGraph vs DTO)
    // =========================================================================

    @Query("SELECT s FROM Show s ORDER BY s.id ASC")
    List<Show> findAllOrderedForLazyExperiment();

    @Query("SELECT s FROM Show s JOIN FETCH s.movie ORDER BY s.id ASC")
    List<Show> findAllWithMovieJoinFetch();

    @EntityGraph(attributePaths = {"movie"})
    @Query("SELECT s FROM Show s ORDER BY s.id ASC")
    List<Show> findAllWithMovieEntityGraph();

    @Query("""
        SELECT new com.ticketbooking.show.dto.ShowMovieSummaryDto(
            s.id,
            s.showTime,
            s.basePrice,
            s.status,
            m.id,
            m.title,
            m.language,
            m.durationMinutes
        )
        FROM Show s
        JOIN s.movie m
        ORDER BY s.id ASC
    """)
    List<ShowMovieSummaryDto> findAllShowMovieSummaries();
}
