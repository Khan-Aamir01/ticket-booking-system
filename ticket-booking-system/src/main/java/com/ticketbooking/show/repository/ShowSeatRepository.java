package com.ticketbooking.show.repository;

import com.ticketbooking.show.dto.ShowSeatResponse;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/**
 * Spring Data JPA repository for ShowSeat inventory instances.
 */
@Repository
public interface ShowSeatRepository extends JpaRepository<ShowSeat, Long> {

    /**
     * Single query fetch of all ShowSeat entities with their physical Seat details.
     * Prevents N+1 queries using JOIN FETCH.
     */
    @Query("""
        SELECT ss FROM ShowSeat ss
        JOIN FETCH ss.seat s
        WHERE ss.show.id = :showId
        ORDER BY s.seatRow ASC, s.seatNumber ASC
    """)
    List<ShowSeat> findByShowIdWithSeats(@Param("showId") Long showId);

    /**
     * Single query DTO projection returning ShowSeatResponse with effective availability.
     * Evaluates HELD seats with expired hold_expires_at as AVAILABLE directly within SQL.
     */
    @Query("""
        SELECT new com.ticketbooking.show.dto.ShowSeatResponse(
            ss.id,
            s.id,
            s.seatNumber,
            s.seatRow,
            s.seatType,
            ss.price,
            CASE
                WHEN (ss.status = com.ticketbooking.show.entity.ShowSeatStatus.HELD OR ss.status = com.ticketbooking.show.entity.ShowSeatStatus.LOCKED)
                     AND ss.holdExpiresAt IS NOT NULL
                     AND ss.holdExpiresAt < :now
                THEN com.ticketbooking.show.entity.ShowSeatStatus.AVAILABLE
                ELSE ss.status
            END
        )
        FROM ShowSeat ss
        JOIN ss.seat s
        WHERE ss.show.id = :showId
        ORDER BY s.seatRow ASC, s.seatNumber ASC
    """)
    List<ShowSeatResponse> findSeatsByShowIdProjected(@Param("showId") Long showId, @Param("now") Instant now);

    long countByShowIdAndStatus(Long showId, ShowSeatStatus status);
}
