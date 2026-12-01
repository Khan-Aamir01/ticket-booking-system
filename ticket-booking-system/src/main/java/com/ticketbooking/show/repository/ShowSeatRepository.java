package com.ticketbooking.show.repository;

import com.ticketbooking.show.dto.ShowSeatResponse;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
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

    @Query("""
        SELECT ss FROM ShowSeat ss
        JOIN FETCH ss.seat s
        WHERE ss.id IN :ids
    """)
    List<ShowSeat> findByIdInWithSeats(@Param("ids") Collection<Long> ids);

    /**
     * Acquires exclusive row-level pessimistic locks (SELECT ... FOR UPDATE) on the requested show seats,
     * fetched in strict ascending seat ID order to eliminate deadlock conditions across concurrent transactions.
     * Sets a 3-second lock timeout hint to prevent indefinite blocking in Oracle.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({
            @QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"),
            @QueryHint(name = "javax.persistence.lock.timeout", value = "3000"),
            @QueryHint(name = "org.hibernate.timeout", value = "3")
    })
    @Query("""
        SELECT ss FROM ShowSeat ss
        JOIN FETCH ss.seat s
        WHERE ss.id IN :ids
        ORDER BY ss.id ASC
    """)
    List<ShowSeat> findByIdInWithPessimisticLock(@Param("ids") Collection<Long> ids);

    /**
     * Executes an atomic conditional UPDATE batch on requested seats for a show.
     * Places a checkout hold (status='HELD', reservationId, holdExpiresAt) if and only if
     * the seat is currently AVAILABLE or its prior hold has expired (holdExpiresAt < :now).
     *
     * <p>Returns the count of successfully updated rows.
     * If affected rows != requested seats count, the caller must roll back the transaction
     * to eliminate partial holds.
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query("""
        UPDATE ShowSeat ss
        SET ss.status = com.ticketbooking.show.entity.ShowSeatStatus.HELD,
            ss.reservationId = :reservationId,
            ss.holdExpiresAt = :holdExpiresAt,
            ss.version = ss.version + 1
        WHERE ss.show.id = :showId
          AND ss.id IN :seatIds
          AND (
               ss.status = com.ticketbooking.show.entity.ShowSeatStatus.AVAILABLE
            OR (
                (ss.status = com.ticketbooking.show.entity.ShowSeatStatus.HELD OR ss.status = com.ticketbooking.show.entity.ShowSeatStatus.LOCKED)
                AND ss.holdExpiresAt IS NOT NULL
                AND ss.holdExpiresAt < :now
               )
          )
    """)
    int acquireSeatsConditionally(
            @Param("showId") Long showId,
            @Param("seatIds") Collection<Long> seatIds,
            @Param("reservationId") Long reservationId,
            @Param("holdExpiresAt") Instant holdExpiresAt,
            @Param("now") Instant now
    );

    /**
     * Atomically releases seats tied to an expired reservation back to AVAILABLE status.
     * Clears reservationId and holdExpiresAt, and increments version.
     * Only updates seats currently in HELD or LOCKED status associated with this reservationId.
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query("""
        UPDATE ShowSeat ss
        SET ss.status = com.ticketbooking.show.entity.ShowSeatStatus.AVAILABLE,
            ss.reservationId = NULL,
            ss.holdExpiresAt = NULL,
            ss.version = ss.version + 1,
            ss.updatedAt = :now
        WHERE ss.reservationId = :reservationId
          AND (ss.status = com.ticketbooking.show.entity.ShowSeatStatus.HELD
               OR ss.status = com.ticketbooking.show.entity.ShowSeatStatus.LOCKED)
    """)
    int releaseSeatsForExpiredReservation(
            @Param("reservationId") Long reservationId,
            @Param("now") Instant now
    );

    /**
     * Atomically transitions held seats for a confirmed reservation to permanent BOOKED status.
     * Clears holdExpiresAt since seats are now permanently sold.
     */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE ShowSeat ss
        SET ss.status = com.ticketbooking.show.entity.ShowSeatStatus.BOOKED,
            ss.holdExpiresAt = NULL,
            ss.version = ss.version + 1,
            ss.updatedAt = :now
        WHERE ss.reservationId = :reservationId
          AND (ss.status = com.ticketbooking.show.entity.ShowSeatStatus.HELD
               OR ss.status = com.ticketbooking.show.entity.ShowSeatStatus.LOCKED)
    """)
    int bookSeatsForConfirmedReservation(
            @Param("reservationId") Long reservationId,
            @Param("now") Instant now
    );

    /**
     * Releases seats belonging to a cancelled booking (including BOOKED seats after confirmation)
     * back to AVAILABLE inventory and clears reservation ownership.
     */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE ShowSeat ss
        SET ss.status = com.ticketbooking.show.entity.ShowSeatStatus.AVAILABLE,
            ss.reservationId = NULL,
            ss.holdExpiresAt = NULL,
            ss.version = ss.version + 1,
            ss.updatedAt = :now
        WHERE ss.reservationId = :reservationId
          AND (ss.status = com.ticketbooking.show.entity.ShowSeatStatus.BOOKED
               OR ss.status = com.ticketbooking.show.entity.ShowSeatStatus.HELD
               OR ss.status = com.ticketbooking.show.entity.ShowSeatStatus.LOCKED)
    """)
    int releaseSeatsForCancelledBooking(
            @Param("reservationId") Long reservationId,
            @Param("now") Instant now
    );

    /**
     * Finds show seat IDs currently associated with a given reservation.
     */
    @Query("""
        SELECT ss.id FROM ShowSeat ss
        WHERE ss.reservationId = :reservationId
    """)
    List<Long> findSeatIdsByReservationId(@Param("reservationId") Long reservationId);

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
