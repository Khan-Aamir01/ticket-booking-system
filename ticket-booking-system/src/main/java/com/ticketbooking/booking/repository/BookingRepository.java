package com.ticketbooking.booking.repository;

import com.ticketbooking.booking.entity.Booking;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA repository for Booking entities.
 */
@Repository
public interface BookingRepository extends JpaRepository<Booking, Long> {

    Optional<Booking> findByReservationId(Long reservationId);

    Optional<Booking> findByIdempotencyKey(String idempotencyKey);

    Optional<Booking> findByBookingReference(String bookingReference);

    Page<Booking> findByUserId(Long userId, Pageable pageable);

    @Query("""
        SELECT b FROM Booking b
        JOIN FETCH b.user u
        JOIN FETCH b.show s
        JOIN FETCH s.movie m
        JOIN FETCH s.screen sc
        JOIN FETCH sc.theatre t
        JOIN FETCH b.reservation r
        LEFT JOIN FETCH r.reservationSeats rs
        LEFT JOIN FETCH rs.showSeat ss
        LEFT JOIN FETCH ss.seat st
        WHERE b.id = :id
    """)
    Optional<Booking> findByIdWithDetails(@Param("id") Long id);

    @Query(
        value = """
            SELECT b FROM Booking b
            JOIN FETCH b.user u
            JOIN FETCH b.show s
            JOIN FETCH s.movie m
            JOIN FETCH s.screen sc
            JOIN FETCH sc.theatre t
            WHERE b.user.id = :userId
        """,
        countQuery = "SELECT COUNT(b) FROM Booking b WHERE b.user.id = :userId"
    )
    Page<Booking> findByUserIdWithDetails(@Param("userId") Long userId, Pageable pageable);

    /**
     * Keyset (cursor) pagination ordered by (created_at, id) backed by idx_bookings_user_created_id,
     * avoiding deep OFFSET/FETCH scan-and-discard overhead.
     */
    @Query("""
        SELECT b FROM Booking b
        WHERE b.user.id = :userId
          AND (:lastCreatedAt IS NULL
               OR (b.createdAt <= :lastCreatedAt
                   AND (b.createdAt < :lastCreatedAt OR b.id < :lastId)))
        ORDER BY b.createdAt DESC, b.id DESC
    """)
    List<Booking> findByUserIdKeyset(
            @Param("userId") Long userId,
            @Param("lastCreatedAt") Instant lastCreatedAt,
            @Param("lastId") Long lastId,
            Pageable pageable
    );

    /**
     * Atomically transitions a Booking from PENDING_PAYMENT to CONFIRMED.
     * Returns 1 if transitioned; 0 if already confirmed, expired, or cancelled.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Booking b
        SET b.status = com.ticketbooking.booking.entity.BookingStatus.CONFIRMED,
            b.bookingTime = :now,
            b.version = b.version + 1,
            b.updatedAt = :now
        WHERE b.id = :bookingId
          AND b.status = com.ticketbooking.booking.entity.BookingStatus.PENDING_PAYMENT
    """)
    int confirmBookingConditionally(@Param("bookingId") Long bookingId, @Param("now") Instant now);

    /**
     * Atomically transitions a Booking from PENDING_PAYMENT to EXPIRED.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Booking b
        SET b.status = com.ticketbooking.booking.entity.BookingStatus.EXPIRED,
            b.version = b.version + 1,
            b.updatedAt = :now
        WHERE b.id = :bookingId
          AND b.status = com.ticketbooking.booking.entity.BookingStatus.PENDING_PAYMENT
    """)
    int expireBookingConditionally(@Param("bookingId") Long bookingId, @Param("now") Instant now);

    /**
     * Atomically transitions a Booking from PENDING_PAYMENT to FAILED (e.g. seat reassignment conflict).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Booking b
        SET b.status = com.ticketbooking.booking.entity.BookingStatus.FAILED,
            b.version = b.version + 1,
            b.updatedAt = :now
        WHERE b.id = :bookingId
          AND b.status = com.ticketbooking.booking.entity.BookingStatus.PENDING_PAYMENT
    """)
    int failBookingConditionally(@Param("bookingId") Long bookingId, @Param("now") Instant now);

    /**
     * Atomically cancels a Booking from PENDING_PAYMENT or CONFIRMED status.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Booking b
        SET b.status = com.ticketbooking.booking.entity.BookingStatus.CANCELLED,
            b.version = b.version + 1,
            b.updatedAt = :now
        WHERE b.id = :bookingId
          AND (b.status = com.ticketbooking.booking.entity.BookingStatus.PENDING_PAYMENT
               OR b.status = com.ticketbooking.booking.entity.BookingStatus.CONFIRMED)
    """)
    int cancelBookingConditionally(@Param("bookingId") Long bookingId, @Param("now") Instant now);
}
