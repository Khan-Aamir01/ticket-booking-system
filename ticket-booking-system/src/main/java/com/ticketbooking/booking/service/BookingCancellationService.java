package com.ticketbooking.booking.service;

import com.ticketbooking.booking.dto.BookingResponse;
import com.ticketbooking.booking.dto.CancelBookingRequest;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.booking.mapper.BookingMapper;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.state.StateTransitionEnforcer;
import com.ticketbooking.messaging.event.BookingCancelled;
import com.ticketbooking.messaging.outbox.OutboxService;
import com.ticketbooking.payment.entity.Payment;
import com.ticketbooking.payment.entity.PaymentRefund;
import com.ticketbooking.payment.entity.PaymentRefundStatus;
import com.ticketbooking.payment.entity.PaymentStatus;
import com.ticketbooking.payment.repository.PaymentRepository;
import com.ticketbooking.payment.service.PaymentService;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.user.entity.UserRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Orchestrates booking cancellations (both PENDING_PAYMENT and post-confirmation CONFIRMED),
 * atomically returning seats to AVAILABLE, restoring show capacity, and issuing refunds via
 * {@link PaymentService#executeRefundOutsideTx} outside any long DB transaction.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookingCancellationService {

    private final BookingRepository bookingRepository;
    private final BookingService bookingService;
    private final BookingMapper bookingMapper;
    private final PaymentRepository paymentRepository;
    private final PaymentService paymentService;
    private final ShowSeatRepository showSeatRepository;
    private final ShowRepository showRepository;
    private final PlatformTransactionManager transactionManager;

    @Autowired(required = false)
    private OutboxService outboxService;

    private record CancellationPrep(
            Long bookingId,
            List<Long> paymentIdsToRefund,
            String reason
    ) {}

    public BookingResponse cancelBooking(
            Long bookingId,
            CancelBookingRequest request,
            Authentication authentication
    ) {
        String actor = authentication.getName();
        String reason = (request != null && request.reason() != null && !request.reason().isBlank())
                ? request.reason().trim()
                : "Cancelled by customer";

        // 1. Short Tx: Validate ownership & state, cancel booking, release seats -> AVAILABLE
        CancellationPrep prep = executeInTx(false, () -> cancelBookingTx(bookingId, reason, actor, authentication));

        // 2. Outside DB Tx: Process gateway refunds for any captured payments
        for (Long paymentId : prep.paymentIdsToRefund()) {
            PaymentRefund refund = paymentService.executeRefundOutsideTx(paymentId, bookingId, prep.reason(), actor);
            if (refund.getStatus() == PaymentRefundStatus.COMPLETED) {
                executeInTx(false, () -> {
                    Booking cancelled = bookingRepository.findByIdWithDetails(bookingId).orElse(null);
                    if (cancelled != null) {
                        bookingService.recordBookingEvent(
                                cancelled,
                                "BOOKING_REFUNDED",
                                Map.of(
                                        "bookingReference", cancelled.getBookingReference(),
                                        "paymentId", paymentId,
                                        "refundReference", refund.getRefundReference(),
                                        "gatewayRefundId", refund.getGatewayRefundId() != null ? refund.getGatewayRefundId() : "",
                                        "amount", refund.getAmount(),
                                        "reason", prep.reason()
                                ),
                                actor
                        );
                    }
                    return null;
                });
            }
        }

        // 3. Return updated BookingResponse
        return executeInTx(true, () -> {
            Booking updated = bookingRepository.findByIdWithDetails(bookingId)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
            return bookingMapper.toResponse(updated);
        });
    }

    private CancellationPrep cancelBookingTx(
            Long bookingId,
            String reason,
            String actor,
            Authentication authentication
    ) {
        Booking booking = bookingRepository.findByIdWithDetails(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));

        validateOwnershipOrAdmin(booking, authentication);

        BookingStatus previousStatus = booking.getStatus();
        StateTransitionEnforcer.validateBookingTransition(previousStatus, BookingStatus.CANCELLED, bookingId);

        Instant now = Instant.now();
        if (booking.getShow() != null && booking.getShow().getShowTime() != null
                && booking.getShow().getShowTime().isBefore(now)) {
            throw new InvalidStateException("Cannot cancel booking after the show has already started");
        }

        int cancelledRows = bookingRepository.cancelBookingConditionally(bookingId, now);
        if (cancelledRows == 0) {
            Booking latest = bookingRepository.findById(bookingId)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
            StateTransitionEnforcer.validateBookingTransition(latest.getStatus(), BookingStatus.CANCELLED, bookingId);
        }

        // Release BOOKED / HELD seats back to AVAILABLE inventory
        int releasedSeats = 0;
        if (booking.getReservation() != null) {
            releasedSeats = showSeatRepository.releaseSeatsForCancelledBooking(booking.getReservation().getId(), now);
            if (releasedSeats > 0 && booking.getShow() != null) {
                showRepository.incrementAvailableSeats(booking.getShow().getId(), releasedSeats);
            }
        }

        Booking cancelledBooking = bookingRepository.findByIdWithDetails(bookingId).orElseThrow();
        bookingService.recordBookingEvent(
                cancelledBooking,
                "BOOKING_CANCELLED",
                Map.of(
                        "oldStatus", previousStatus.name(),
                        "newStatus", BookingStatus.CANCELLED.name(),
                        "bookingReference", cancelledBooking.getBookingReference(),
                        "releasedSeatsCount", releasedSeats,
                        "reason", reason
                ),
                actor
        );

        // Collect all payments needing refund (SUCCESS or REFUND_REQUIRED)
        List<Long> refundablePaymentIds = paymentRepository.findByBookingIdOrderByAttemptNumberAsc(bookingId).stream()
                .filter(p -> p.getStatus() == PaymentStatus.SUCCESS || p.getStatus() == PaymentStatus.REFUND_REQUIRED)
                .map(Payment::getId)
                .toList();

        if (outboxService != null) {
            outboxService.enqueue("BOOKING", BookingCancelled.of(
                    cancelledBooking.getId(),
                    cancelledBooking.getUser() != null ? cancelledBooking.getUser().getId() : null,
                    cancelledBooking.getTotalAmount(),
                    cancelledBooking.getBookingReference(),
                    reason,
                    !refundablePaymentIds.isEmpty()
            ));
        }

        log.info("Cancelled booking {} (previous status: {}), released {} seat(s) to AVAILABLE; {} payment(s) queued for refund",
                cancelledBooking.getBookingReference(), previousStatus, releasedSeats, refundablePaymentIds.size());

        return new CancellationPrep(bookingId, refundablePaymentIds, reason);
    }

    private <T> T executeInTx(boolean readOnly, java.util.function.Supplier<T> action) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        template.setReadOnly(readOnly);
        return template.execute(status -> action.get());
    }

    private void validateOwnershipOrAdmin(Booking booking, Authentication authentication) {
        boolean isAdmin = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_" + UserRole.ADMIN.name())
                        || a.getAuthority().equals(UserRole.ADMIN.name()));
        if (isAdmin) {
            return;
        }
        String email = authentication.getName();
        if (booking.getUser() == null || !Objects.equals(booking.getUser().getEmail(), email)) {
            throw new AccessDeniedException("You are not authorized to cancel this booking");
        }
    }
}
