package com.ticketbooking.reservation.repository;

import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    Optional<Reservation> findByIdempotencyKey(String idempotencyKey);

    Optional<Reservation> findByReservationToken(String reservationToken);

    @Query("""
        SELECT r FROM Reservation r
        JOIN FETCH r.user u
        JOIN FETCH r.show s
        JOIN FETCH s.movie m
        JOIN FETCH s.screen sc
        JOIN FETCH sc.theatre t
        WHERE r.id = :id
    """)
    Optional<Reservation> findByIdWithDetails(@Param("id") Long id);

    @Query("""
        SELECT r FROM Reservation r
        JOIN FETCH r.user u
        JOIN FETCH r.show s
        WHERE r.idempotencyKey = :key
    """)
    Optional<Reservation> findByIdempotencyKeyWithDetails(@Param("key") String key);

    @Query("""
        SELECT r FROM Reservation r
        JOIN FETCH r.user u
        JOIN FETCH r.show s
        WHERE r.user.id = :userId AND r.idempotencyKey = :key
    """)
    Optional<Reservation> findByUserIdAndIdempotencyKeyWithDetails(@Param("userId") Long userId, @Param("key") String key);

    List<Reservation> findByUserId(Long userId);

    List<Reservation> findByStatusAndExpiresAtBefore(ReservationStatus status, Instant deadline);

    /**
     * Finds candidates for expiration in bounded batches using Spring Data Pageable.
     * Selects IDs of reservations currently in HELD status whose expiresAt is before :now.
     */
    @Query("""
        SELECT r.id FROM Reservation r
        WHERE r.status = com.ticketbooking.reservation.entity.ReservationStatus.HELD
          AND r.expiresAt < :now
        ORDER BY r.expiresAt ASC
    """)
    List<Long> findExpiredCandidateIds(
            @Param("now") Instant now,
            org.springframework.data.domain.Pageable pageable
    );

    /**
     * Atomically transitions a reservation from HELD to EXPIRED.
     * Enforces conditional update: WHERE id = :id AND status = 'HELD' AND expires_at < :now.
     * Returns 1 if transitioned successfully; 0 if already processed or transitioned (e.g. by payment confirmation).
     */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Reservation r
        SET r.status = com.ticketbooking.reservation.entity.ReservationStatus.EXPIRED,
            r.version = r.version + 1,
            r.updatedAt = :now
        WHERE r.id = :id
          AND r.status = com.ticketbooking.reservation.entity.ReservationStatus.HELD
          AND r.expiresAt < :now
    """)
    int expireReservationConditionally(
            @Param("id") Long id,
            @Param("now") Instant now
    );

    /**
     * Atomically confirms a reservation from HELD to CONFIRMED (simulating payment callback).
     * Enforces conditional update: WHERE id = :id AND status = 'HELD' AND expires_at >= :now.
     * Guarantees that if a reservation has already been marked EXPIRED, confirmation fails (returns 0).
     */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Reservation r
        SET r.status = com.ticketbooking.reservation.entity.ReservationStatus.CONFIRMED,
            r.version = r.version + 1,
            r.updatedAt = :now
        WHERE r.id = :id
          AND r.status = com.ticketbooking.reservation.entity.ReservationStatus.HELD
          AND r.expiresAt >= :now
    """)
    int confirmReservationConditionally(
            @Param("id") Long id,
            @Param("now") Instant now
    );
}
