package com.ticketbooking.payment.repository;

import com.ticketbooking.payment.entity.PaymentRefund;
import com.ticketbooking.payment.entity.PaymentRefundStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PaymentRefundRepository extends JpaRepository<PaymentRefund, Long> {

    List<PaymentRefund> findByPaymentIdOrderByCreatedAtAsc(Long paymentId);

    List<PaymentRefund> findByBookingIdOrderByCreatedAtAsc(Long bookingId);

    boolean existsByPaymentIdAndStatus(Long paymentId, PaymentRefundStatus status);
}
