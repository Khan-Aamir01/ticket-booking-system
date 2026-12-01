package com.ticketbooking.payment.repository;

import com.ticketbooking.payment.entity.Payment;
import com.ticketbooking.payment.entity.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    Optional<Payment> findByTransactionReference(String transactionReference);

    @Query("""
        SELECT p FROM Payment p
        LEFT JOIN FETCH p.user u
        LEFT JOIN FETCH p.booking b
        LEFT JOIN FETCH p.reservation r
        WHERE p.id = :id
    """)
    Optional<Payment> findByIdWithDetails(@Param("id") Long id);

    @Query("""
        SELECT p FROM Payment p
        LEFT JOIN FETCH p.user u
        LEFT JOIN FETCH p.booking b
        LEFT JOIN FETCH p.reservation r
        WHERE p.idempotencyKey = :idempotencyKey
    """)
    Optional<Payment> findByIdempotencyKeyWithDetails(@Param("idempotencyKey") String idempotencyKey);

    /**
     * Acquires a row-level pessimistic write lock on the payment record
     * so concurrent duplicate callbacks serialize cleanly without optimistic lock collisions.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id")
    Optional<Payment> findByIdForUpdate(@Param("id") Long id);

    List<Payment> findByBookingIdOrderByAttemptNumberAsc(Long bookingId);

    long countByBookingId(Long bookingId);

    boolean existsByBookingIdAndStatus(Long bookingId, PaymentStatus status);

    /**
     * Atomically transitions a Payment from INITIATED or PENDING to SUCCESS.
     * Returns 1 if this transaction won the state transition; 0 if already settled or terminal.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Payment p
        SET p.status = com.ticketbooking.payment.entity.PaymentStatus.SUCCESS,
            p.failureReason = NULL,
            p.version = p.version + 1,
            p.updatedAt = :now
        WHERE p.id = :paymentId
          AND (p.status = com.ticketbooking.payment.entity.PaymentStatus.INITIATED
               OR p.status = com.ticketbooking.payment.entity.PaymentStatus.PENDING)
    """)
    int confirmPaymentConditionally(@Param("paymentId") Long paymentId, @Param("now") Instant now);

    /**
     * Atomically transitions a Payment from INITIATED or PENDING to FAILED.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Payment p
        SET p.status = com.ticketbooking.payment.entity.PaymentStatus.FAILED,
            p.failureReason = :failureReason,
            p.version = p.version + 1,
            p.updatedAt = :now
        WHERE p.id = :paymentId
          AND (p.status = com.ticketbooking.payment.entity.PaymentStatus.INITIATED
               OR p.status = com.ticketbooking.payment.entity.PaymentStatus.PENDING)
    """)
    int failPaymentConditionally(
            @Param("paymentId") Long paymentId,
            @Param("failureReason") String failureReason,
            @Param("now") Instant now
    );

    /**
     * Atomically transitions a Payment from INITIATED to PENDING (async or lost response).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Payment p
        SET p.status = com.ticketbooking.payment.entity.PaymentStatus.PENDING,
            p.failureReason = :failureReason,
            p.version = p.version + 1,
            p.updatedAt = :now
        WHERE p.id = :paymentId
          AND p.status = com.ticketbooking.payment.entity.PaymentStatus.INITIATED
    """)
    int markPaymentPendingConditionally(
            @Param("paymentId") Long paymentId,
            @Param("failureReason") String failureReason,
            @Param("now") Instant now
    );

    /**
     * Atomically marks a Payment as REFUND_REQUIRED when payment capture occurred after hold expiry,
     * seat reassignment, or concurrent cancellation.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Payment p
        SET p.status = com.ticketbooking.payment.entity.PaymentStatus.REFUND_REQUIRED,
            p.failureReason = :reason,
            p.version = p.version + 1,
            p.updatedAt = :now
        WHERE p.id = :paymentId
          AND (p.status = com.ticketbooking.payment.entity.PaymentStatus.INITIATED
               OR p.status = com.ticketbooking.payment.entity.PaymentStatus.PENDING
               OR p.status = com.ticketbooking.payment.entity.PaymentStatus.SUCCESS)
    """)
    int markPaymentRefundRequiredConditionally(
            @Param("paymentId") Long paymentId,
            @Param("reason") String reason,
            @Param("now") Instant now
    );

    /**
     * Atomically transitions a Payment to REFUNDED when refund/compensation completes.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Payment p
        SET p.status = com.ticketbooking.payment.entity.PaymentStatus.REFUNDED,
            p.failureReason = :reason,
            p.version = p.version + 1,
            p.updatedAt = :now
        WHERE p.id = :paymentId
          AND (p.status = com.ticketbooking.payment.entity.PaymentStatus.INITIATED
               OR p.status = com.ticketbooking.payment.entity.PaymentStatus.PENDING
               OR p.status = com.ticketbooking.payment.entity.PaymentStatus.SUCCESS
               OR p.status = com.ticketbooking.payment.entity.PaymentStatus.REFUND_REQUIRED)
    """)
    int refundPaymentConditionally(
            @Param("paymentId") Long paymentId,
            @Param("reason") String reason,
            @Param("now") Instant now
    );

    /**
     * Finds bounded batches of payments stuck in PENDING beyond a cutoff timestamp for reconciliation.
     */
    @Query("""
        SELECT p.id FROM Payment p
        WHERE p.status = :status
          AND p.updatedAt < :cutoff
        ORDER BY p.createdAt ASC
    """)
    List<Long> findStuckPendingPaymentIds(
            @Param("status") PaymentStatus status,
            @Param("cutoff") Instant cutoff,
            org.springframework.data.domain.Pageable pageable
    );
}
