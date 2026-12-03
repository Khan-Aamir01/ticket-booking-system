package com.ticketbooking.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.metrics.BookingMetricsService;
import com.ticketbooking.common.state.StateTransitionEnforcer;
import com.ticketbooking.common.util.LogMaskingUtils;
import com.ticketbooking.messaging.event.BookingConfirmed;
import com.ticketbooking.messaging.event.PaymentFailed;
import com.ticketbooking.messaging.outbox.OutboxService;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest.CallbackStatus;
import com.ticketbooking.payment.dto.PaymentResponse;
import com.ticketbooking.payment.entity.Payment;
import com.ticketbooking.payment.entity.PaymentEvent;
import com.ticketbooking.payment.entity.PaymentRefund;
import com.ticketbooking.payment.entity.PaymentRefundStatus;
import com.ticketbooking.payment.entity.PaymentStatus;
import com.ticketbooking.payment.gateway.MockPaymentGatewayProperties;
import com.ticketbooking.payment.gateway.PaymentGateway;
import com.ticketbooking.payment.gateway.PaymentGatewayRequest;
import com.ticketbooking.payment.gateway.PaymentGatewayResult;
import com.ticketbooking.payment.gateway.PaymentGatewayResult.GatewayOutcome;
import com.ticketbooking.payment.gateway.PaymentGatewayStatusResult;
import com.ticketbooking.payment.gateway.PaymentGatewayTimeoutException;
import com.ticketbooking.payment.gateway.PaymentRefundRequest;
import com.ticketbooking.payment.gateway.PaymentRefundResult;
import com.ticketbooking.payment.mapper.PaymentMapper;
import com.ticketbooking.payment.repository.PaymentEventRepository;
import com.ticketbooking.payment.repository.PaymentRefundRepository;
import com.ticketbooking.payment.repository.PaymentRepository;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.repository.ReservationSeatRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Orchestrates payment attempts, external gateway calls, asynchronous webhook callbacks,
 * compensation refunds on late/reassigned payments, and reconciliation settlement.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final PaymentEventRepository paymentEventRepository;
    private final PaymentRefundRepository paymentRefundRepository;
    private final BookingRepository bookingRepository;
    private final BookingService bookingService;
    private final ReservationRepository reservationRepository;
    private final ReservationSeatRepository reservationSeatRepository;
    private final ShowSeatRepository showSeatRepository;
    private final UserRepository userRepository;
    private final PaymentGateway paymentGateway;
    private final MockPaymentGatewayProperties mockGatewayProperties;
    private final PaymentMapper paymentMapper;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;

    @Autowired(required = false)
    private OutboxService outboxService;

    @Autowired(required = false)
    private BookingMetricsService metricsService;

    /**
     * Internal exception thrown inside a confirmation transaction when Reservation expiry
     * or ShowSeat reassignment is detected. Triggers full rollback of partial confirmation updates
     * followed by explicit compensation (REFUND_REQUIRED -> gateway refund -> REFUNDED + Booking EXPIRED/FAILED).
     */
    private static class CompensationRequiredException extends RuntimeException {
        private final BookingStatus targetBookingStatus;
        private final boolean expireReservationIfHeld;

        CompensationRequiredException(String message, BookingStatus targetBookingStatus, boolean expireReservationIfHeld) {
            super(message);
            this.targetBookingStatus = targetBookingStatus;
            this.expireReservationIfHeld = expireReservationIfHeld;
        }

        BookingStatus getTargetBookingStatus() {
            return targetBookingStatus;
        }

        boolean isExpireReservationIfHeld() {
            return expireReservationIfHeld;
        }
    }

    private record AttemptCreationContext(
            Long paymentId,
            PaymentResponse idempotentReplay,
            PaymentGatewayRequest gatewayRequest,
            String callerEmail
    ) {}

    private record OutcomeResolution(
            PaymentResponse response,
            boolean duplicateCallbackSimulation,
            Long paymentId,
            String transactionReference,
            String gatewayTransactionId,
            CallbackStatus simulatedCallbackStatus
    ) {}

    private record CompensationPreparation(
            Long refundId,
            PaymentRefundRequest refundRequest
    ) {}

    /**
     * Initiates a payment attempt for a booking in PENDING_PAYMENT state.
     * Executes remote gateway calls strictly outside any active DB transaction.
     */
    public PaymentResponse initiatePayment(InitiatePaymentRequest request, Authentication authentication) {
        String callerEmail = authentication.getName();

        // PHASE 1: Short DB Transaction - Validate & Persist INITIATED attempt row
        AttemptCreationContext context;
        try {
            context = executeInTx(false, () -> createPaymentAttemptTx(request, callerEmail, authentication));
        } catch (DataIntegrityViolationException dive) {
            log.warn("Concurrent payment initiation detected for idempotencyKey={}; returning winner",
                    request.idempotencyKey());
            return executeInTx(true, () -> {
                Payment existing = paymentRepository.findByIdempotencyKeyWithDetails(request.idempotencyKey())
                        .orElseThrow(() -> dive);
                validateOwnershipOrAdmin(existing, authentication);
                return loadPaymentResponse(existing, false);
            });
        }

        if (context.idempotentReplay() != null) {
            return context.idempotentReplay();
        }

        // PHASE 2: Remote Gateway I/O (MUST BE OUTSIDE ANY DB TRANSACTION)
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "CRITICAL DESIGN INVARIANT VIOLATED: PaymentGateway called inside an active database transaction!");
        }

        PaymentGatewayResult gatewayResult = null;
        boolean gatewayTimeout = false;
        String unexpectedError = null;

        try {
            gatewayResult = paymentGateway.initiatePayment(context.gatewayRequest());
        } catch (PaymentGatewayTimeoutException timeoutEx) {
            gatewayTimeout = true;
            log.warn("Payment gateway response lost/timed out for paymentId={} txnRef={}: {}",
                    context.paymentId(), context.gatewayRequest().transactionReference(), timeoutEx.getMessage());
        } catch (RuntimeException ex) {
            unexpectedError = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            log.error("Unexpected payment gateway error for paymentId={} txnRef={}: {}",
                    context.paymentId(), context.gatewayRequest().transactionReference(), unexpectedError, ex);
        }

        // PHASE 3: Short DB Transaction - Apply Gateway Outcome Conditionally
        final PaymentGatewayResult finalResult = gatewayResult;
        final boolean finalTimeout = gatewayTimeout;
        final String finalUnexpectedError = unexpectedError;

        OutcomeResolution resolution;
        try {
            resolution = executeInTx(false, () ->
                    applyGatewayOutcomeTx(context.paymentId(), finalResult, finalTimeout, finalUnexpectedError, callerEmail)
            );
        } catch (CompensationRequiredException compEx) {
            executeCompensationOutsideLongTx(
                    context.paymentId(),
                    context.gatewayRequest().bookingId(),
                    finalResult != null ? finalResult.gatewayTransactionId() : null,
                    finalResult != null ? finalResult.rawResponse() : null,
                    null,
                    compEx,
                    callerEmail
            );
            throw new InvalidStateException(compEx.getMessage());
        }

        if (resolution.duplicateCallbackSimulation()) {
            scheduleSimulatedDuplicateCallbacks(
                    resolution.paymentId(),
                    resolution.transactionReference(),
                    resolution.gatewayTransactionId(),
                    resolution.simulatedCallbackStatus()
            );
        }

        return resolution.response();
    }

    /**
     * Processes an incoming asynchronous payment callback (webhook) in one short transaction
     * using conditional UPDATEs and row counts so duplicate/concurrent callbacks are safe no-ops.
     */
    public PaymentResponse processCallback(Long paymentId, PaymentCallbackRequest request, String actor) {
        String effectiveActor = (actor != null && !actor.isBlank()) ? actor : "GATEWAY_CALLBACK";

        try {
            OutcomeResolution resolution = executeInTx(false, () ->
                    applyCallbackTx(paymentId, request, effectiveActor)
            );
            return resolution.response();
        } catch (CompensationRequiredException compEx) {
            executeCompensationOutsideLongTx(
                    paymentId,
                    null,
                    request.gatewayTransactionId(),
                    request.rawPayload(),
                    Instant.now(),
                    compEx,
                    effectiveActor
            );
            throw new InvalidStateException(compEx.getMessage());
        }
    }

    /**
     * Reconciles a stuck PENDING payment after querying the gateway's true status.
     */
    public PaymentResponse reconcilePaymentStatus(
            Long paymentId,
            PaymentGatewayStatusResult statusResult,
            String actor
    ) {
        String effectiveActor = (actor != null && !actor.isBlank()) ? actor : "PAYMENT_RECONCILER";

        if (statusResult.outcome() == GatewayOutcome.PENDING) {
            return executeInTx(false, () -> {
                Payment existing = paymentRepository.findByIdWithDetails(paymentId)
                        .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));
                if (existing.getStatus() == PaymentStatus.PENDING) {
                    recordPaymentEvent(
                            existing,
                            "PAYMENT_RECONCILED",
                            PaymentStatus.PENDING.name(),
                            PaymentStatus.PENDING.name(),
                            Map.of("gatewayOutcome", "PENDING", "note", "Still pending at gateway"),
                            effectiveActor
                    );
                }
                return loadPaymentResponse(existing, false);
            });
        }

        if (statusResult.outcome() == GatewayOutcome.FAILED) {
            return executeInTx(false, () -> {
                Payment existing = paymentRepository.findByIdWithDetails(paymentId)
                        .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));
                if (existing.getStatus() != PaymentStatus.PENDING && existing.getStatus() != PaymentStatus.INITIATED) {
                    return loadPaymentResponse(existing, false);
                }
                Instant now = Instant.now();
                String reason = statusResult.failureReason() != null
                        ? statusResult.failureReason()
                        : "Reconciliation confirmed payment failure at gateway";
                int updated = paymentRepository.failPaymentConditionally(paymentId, reason, now);
                Payment saved = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
                if (updated == 1) {
                    applyGatewayMetadataIfPresent(saved, statusResult.gatewayTransactionId(), statusResult.rawResponse(), null);
                    saved = paymentRepository.saveAndFlush(saved);
                    recordPaymentEvent(
                            saved,
                            "PAYMENT_RECONCILED",
                            existing.getStatus().name(),
                            PaymentStatus.FAILED.name(),
                            Map.of("gatewayOutcome", "FAILED", "failureReason", reason),
                            effectiveActor
                    );
                    recordPaymentEvent(
                            saved,
                            "PAYMENT_FAILED",
                            existing.getStatus().name(),
                            PaymentStatus.FAILED.name(),
                            Map.of("failureReason", reason, "source", "RECONCILIATION"),
                            effectiveActor
                    );
                    enqueuePaymentFailedOutbox(saved, reason);
                }
                return loadPaymentResponse(saved, false);
            });
        }

        // statusResult.outcome() == SUCCESS
        try {
            OutcomeResolution resolution = executeInTx(false, () -> {
                Payment existing = paymentRepository.findByIdWithDetails(paymentId)
                        .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));
                if (existing.getStatus() == PaymentStatus.SUCCESS) {
                    return new OutcomeResolution(loadPaymentResponse(existing, false), false,
                            paymentId, existing.getTransactionReference(), existing.getGatewayTransactionId(), null);
                }
                if (existing.getStatus() != PaymentStatus.PENDING && existing.getStatus() != PaymentStatus.INITIATED) {
                    return new OutcomeResolution(loadPaymentResponse(existing, false), false,
                            paymentId, existing.getTransactionReference(), existing.getGatewayTransactionId(), null);
                }

                return settleSuccessfulPaymentConditionallyTx(
                        paymentId,
                        existing.getStatus(),
                        existing.getReservation().getId(),
                        existing.getBooking() != null ? existing.getBooking().getId() : null,
                        statusResult.gatewayTransactionId(),
                        statusResult.rawResponse(),
                        null,
                        Instant.now(),
                        "PAYMENT_RECONCILED",
                        effectiveActor
                );
            });
            return resolution.response();
        } catch (CompensationRequiredException compEx) {
            executeCompensationOutsideLongTx(
                    paymentId,
                    null,
                    statusResult.gatewayTransactionId(),
                    statusResult.rawResponse(),
                    null,
                    compEx,
                    effectiveActor
            );
            throw new InvalidStateException(compEx.getMessage());
        }
    }

    /**
     * Executes refund/compensation via the external gateway OUTSIDE any long DB transaction
     * and persists the {@link PaymentRefund} record + REFUNDED transition.
     */
    public PaymentRefund executeRefundOutsideTx(
            Long paymentId,
            Long bookingId,
            String reason,
            String actor
    ) {
        // 1. Short Tx: mark REFUND_REQUIRED + create PENDING PaymentRefund row
        CompensationPreparation prep = executeInTx(false, () -> {
            Instant now = Instant.now();
            Payment payment = paymentRepository.findByIdWithDetails(paymentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));

            PaymentStatus previous = payment.getStatus();
            if (previous != PaymentStatus.REFUND_REQUIRED && previous != PaymentStatus.REFUNDED) {
                int marked = paymentRepository.markPaymentRefundRequiredConditionally(paymentId, reason, now);
                if (marked == 1) {
                    payment = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
                    recordPaymentEvent(
                            payment,
                            "PAYMENT_REFUND_REQUIRED",
                            previous.name(),
                            PaymentStatus.REFUND_REQUIRED.name(),
                            Map.of("reason", reason, "transactionReference", payment.getTransactionReference()),
                            actor
                    );
                }
            }

            Booking booking = (bookingId != null)
                    ? bookingRepository.findByIdWithDetails(bookingId).orElse(payment.getBooking())
                    : payment.getBooking();

            String refundRef = "RFD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
            PaymentRefund pendingRefund = PaymentRefund.builder()
                    .refundReference(refundRef)
                    .payment(payment)
                    .booking(booking)
                    .amount(payment.getAmount())
                    .currency(payment.getCurrency())
                    .reason(reason)
                    .status(PaymentRefundStatus.PENDING)
                    .gatewayProvider(paymentGateway.getProviderName())
                    .build();
            PaymentRefund savedRefund = paymentRefundRepository.saveAndFlush(pendingRefund);

            PaymentRefundRequest gwReq = new PaymentRefundRequest(
                    refundRef,
                    payment.getTransactionReference(),
                    payment.getGatewayTransactionId(),
                    payment.getAmount(),
                    payment.getCurrency(),
                    reason
            );
            return new CompensationPreparation(savedRefund.getId(), gwReq);
        });

        // 2. Outside DB Tx: Call gateway refund endpoint
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("PaymentGateway.refundPayment must NOT execute inside a DB transaction!");
        }

        PaymentRefundResult gwResult;
        try {
            gwResult = paymentGateway.refundPayment(prep.refundRequest());
        } catch (RuntimeException ex) {
            gwResult = new PaymentRefundResult(false, null,
                    ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName(),
                    "{\"status\":\"REFUND_EXCEPTION\"}");
        }

        final PaymentRefundResult finalRefundResult = gwResult;

        // 3. Short Tx: Finalize PaymentRefund record and transition Payment REFUND_REQUIRED -> REFUNDED
        return executeInTx(false, () -> {
            Instant now = Instant.now();
            PaymentRefund refund = paymentRefundRepository.findById(prep.refundId())
                    .orElseThrow(() -> new ResourceNotFoundException("PaymentRefund", prep.refundId()));

            if (finalRefundResult != null && finalRefundResult.success()) {
                refund.setStatus(PaymentRefundStatus.COMPLETED);
                refund.setGatewayRefundId(finalRefundResult.gatewayRefundId());
                refund.setGatewayResponse(finalRefundResult.rawResponse());
                refund = paymentRefundRepository.saveAndFlush(refund);

                int refunded = paymentRepository.refundPaymentConditionally(paymentId, reason, now);
                if (refunded == 1) {
                    Payment settledRefundPayment = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
                    recordPaymentEvent(
                            settledRefundPayment,
                            "PAYMENT_REFUNDED",
                            PaymentStatus.REFUND_REQUIRED.name(),
                            PaymentStatus.REFUNDED.name(),
                            Map.of(
                                    "refundReference", refund.getRefundReference(),
                                    "gatewayRefundId", nullToEmpty(refund.getGatewayRefundId()),
                                    "amount", refund.getAmount(),
                                    "reason", reason
                            ),
                            actor
                    );
                }
            } else {
                refund.setStatus(PaymentRefundStatus.FAILED);
                refund.setGatewayResponse(finalRefundResult != null ? finalRefundResult.rawResponse() : "{}");
                refund = paymentRefundRepository.saveAndFlush(refund);
                log.warn("Gateway refund failed for paymentId={} refundRef={}; Payment remains REFUND_REQUIRED",
                        paymentId, refund.getRefundReference());
            }

            return refund;
        });
    }

    /**
     * Retrieves a single payment attempt and its state transition events, enforcing customer isolation.
     */
    public PaymentResponse getPaymentById(Long paymentId, Authentication authentication) {
        return executeInTx(true, () -> {
            Payment payment = paymentRepository.findByIdWithDetails(paymentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));

            validateOwnershipOrAdmin(payment, authentication);
            return loadPaymentResponse(payment, false);
        });
    }

    /**
     * Retrieves all payment attempts associated with a given booking, ordered by attempt number.
     */
    public List<PaymentResponse> getPaymentsByBookingId(Long bookingId, Authentication authentication) {
        return executeInTx(true, () -> {
            Booking booking = bookingRepository.findByIdWithDetails(bookingId)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));

            if (!isAdmin(authentication)) {
                String email = authentication.getName();
                if (booking.getUser() == null || !Objects.equals(booking.getUser().getEmail(), email)) {
                    throw new AccessDeniedException("You are not authorized to view payments for this booking");
                }
            }

            List<Payment> attempts = paymentRepository.findByBookingIdOrderByAttemptNumberAsc(bookingId);
            return attempts.stream()
                    .map(p -> loadPaymentResponse(p, false))
                    .toList();
        });
    }

    public void recordPaymentEvent(
            Payment payment,
            String eventType,
            String fromStatus,
            String toStatus,
            Object payloadData,
            String actor
    ) {
        String jsonPayload;
        try {
            jsonPayload = objectMapper.writeValueAsString(payloadData);
        } catch (Exception e) {
            log.error("Failed to serialize payment event payload", e);
            jsonPayload = "{\"error\":\"" + e.getMessage() + "\"}";
        }

        PaymentEvent event = PaymentEvent.builder()
                .payment(payment)
                .eventType(eventType)
                .fromStatus(fromStatus)
                .toStatus(toStatus)
                .payload(jsonPayload)
                .createdAt(Instant.now())
                .createdBy(actor != null ? actor : "SYSTEM")
                .build();

        paymentEventRepository.save(event);
    }

    // =========================================================================
    // Transactional Phase Helpers
    // =========================================================================

    private AttemptCreationContext createPaymentAttemptTx(
            InitiatePaymentRequest request,
            String callerEmail,
            Authentication authentication
    ) {
        User caller = userRepository.findByEmail(callerEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User", callerEmail));

        Optional<Payment> existingOpt = paymentRepository.findByIdempotencyKeyWithDetails(request.idempotencyKey());
        if (existingOpt.isPresent()) {
            Payment existing = existingOpt.get();
            validateOwnershipOrAdmin(existing, authentication);
            log.info("Idempotent replay on payment initiation: returning existing paymentId={} txnRef={} for key={}",
                    existing.getId(), existing.getTransactionReference(), request.idempotencyKey());
            return new AttemptCreationContext(existing.getId(), loadPaymentResponse(existing, false), null, callerEmail);
        }

        Booking booking = bookingRepository.findByIdWithDetails(request.bookingId())
                .orElseThrow(() -> new ResourceNotFoundException("Booking", request.bookingId()));

        boolean isOwner = booking.getUser() != null && Objects.equals(booking.getUser().getId(), caller.getId());
        if (!isOwner && !isAdmin(authentication)) {
            log.warn("Access denied: User {} attempted to pay for booking {} owned by user {}",
                    caller.getId(), booking.getId(), booking.getUser() != null ? booking.getUser().getId() : null);
            throw new AccessDeniedException("You are not authorized to initiate payment for this booking");
        }

        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT) {
            throw new InvalidStateException("Cannot initiate payment for booking in status: " + booking.getStatus()
                    + ". Booking must be in PENDING_PAYMENT state.");
        }

        if (paymentRepository.existsByBookingIdAndStatus(booking.getId(), PaymentStatus.SUCCESS)) {
            throw new InvalidStateException("Booking " + booking.getBookingReference()
                    + " already has a successful payment settled.");
        }

        Reservation reservation = booking.getReservation();
        Instant now = Instant.now();
        if (reservation == null || reservation.getStatus() != ReservationStatus.HELD) {
            throw new InvalidStateException("Reservation hold is no longer active (status: "
                    + (reservation != null ? reservation.getStatus() : "NULL") + ")");
        }
        if (reservation.getExpiresAt() != null && reservation.getExpiresAt().isBefore(now)) {
            throw new InvalidStateException("Reservation hold expired at " + reservation.getExpiresAt()
                    + "; cannot initiate new payment");
        }

        int nextAttempt = (int) paymentRepository.countByBookingId(booking.getId()) + 1;
        String txnRef = generateTransactionReference();
        String currency = (request.currency() != null && !request.currency().isBlank())
                ? request.currency().trim().toUpperCase()
                : "INR";

        Payment payment = Payment.builder()
                .reservation(reservation)
                .booking(booking)
                .user(booking.getUser())
                .transactionReference(txnRef)
                .idempotencyKey(request.idempotencyKey())
                .attemptNumber(nextAttempt)
                .amount(booking.getTotalAmount().setScale(2, RoundingMode.HALF_UP))
                .currency(currency)
                .paymentMethod(request.paymentMethod())
                .status(PaymentStatus.INITIATED)
                .gatewayProvider(paymentGateway.getProviderName())
                .build();

        Payment saved = paymentRepository.saveAndFlush(payment);

        recordPaymentEvent(
                saved,
                "PAYMENT_INITIATED",
                null,
                PaymentStatus.INITIATED.name(),
                Map.of(
                        "transactionReference", saved.getTransactionReference(),
                        "attemptNumber", saved.getAttemptNumber(),
                        "bookingId", booking.getId(),
                        "bookingReference", booking.getBookingReference(),
                        "amount", saved.getAmount(),
                        "currency", saved.getCurrency(),
                        "paymentMethod", saved.getPaymentMethod().name(),
                        "gatewayProvider", saved.getGatewayProvider()
                ),
                callerEmail
        );

        PaymentGatewayRequest gwRequest = new PaymentGatewayRequest(
                saved.getId(),
                saved.getTransactionReference(),
                booking.getId(),
                booking.getBookingReference(),
                saved.getAmount(),
                saved.getCurrency(),
                saved.getPaymentMethod(),
                saved.getIdempotencyKey()
        );

        log.info("Persisted Payment Attempt #{} (id={}, txnRef={}) for booking {} before remote gateway call",
                nextAttempt, saved.getId(), txnRef, booking.getBookingReference());

        return new AttemptCreationContext(saved.getId(), null, gwRequest, callerEmail);
    }

    private OutcomeResolution applyGatewayOutcomeTx(
            Long paymentId,
            PaymentGatewayResult result,
            boolean gatewayTimeout,
            String unexpectedError,
            String actorEmail
    ) {
        Payment existing = paymentRepository.findByIdWithDetails(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));

        if (existing.getStatus() != PaymentStatus.INITIATED) {
            return new OutcomeResolution(loadPaymentResponse(existing, false), false,
                    existing.getId(), existing.getTransactionReference(), existing.getGatewayTransactionId(), null);
        }

        Instant now = Instant.now();
        Long reservationId = existing.getReservation().getId();
        Long bookingId = existing.getBooking() != null ? existing.getBooking().getId() : null;

        if (gatewayTimeout) {
            int updated = paymentRepository.markPaymentPendingConditionally(
                    paymentId, "Gateway response lost / timed out", now);
            if (updated == 0) {
                Payment latest = paymentRepository.findByIdWithDetails(paymentId).orElse(existing);
                return new OutcomeResolution(loadPaymentResponse(latest, false), false,
                        latest.getId(), latest.getTransactionReference(), latest.getGatewayTransactionId(), null);
            }

            Payment saved = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
            saved.setGatewayResponse(
                    "{\"status\":\"RESPONSE_LOST\",\"message\":\"Gateway response timed out or lost in transit; awaiting async callback\"}");
            saved = paymentRepository.saveAndFlush(saved);

            recordPaymentEvent(
                    saved,
                    "PAYMENT_RESPONSE_LOST",
                    PaymentStatus.INITIATED.name(),
                    PaymentStatus.PENDING.name(),
                    Map.of("transactionReference", saved.getTransactionReference(), "reason", "Gateway HTTP response lost"),
                    actorEmail
            );

            return new OutcomeResolution(loadPaymentResponse(saved, false), false,
                    saved.getId(), saved.getTransactionReference(), null, null);
        }

        if (unexpectedError != null || result == null) {
            String reason = unexpectedError != null ? unexpectedError : "Empty response from gateway";
            int updated = paymentRepository.failPaymentConditionally(paymentId, reason, now);
            Payment latest = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
            if (updated == 1) {
                latest.setGatewayResponse("{\"status\":\"ERROR\",\"reason\":\"" + reason + "\"}");
                latest = paymentRepository.saveAndFlush(latest);
                recordPaymentEvent(
                        latest,
                        "PAYMENT_FAILED",
                        PaymentStatus.INITIATED.name(),
                        PaymentStatus.FAILED.name(),
                        Map.of("transactionReference", latest.getTransactionReference(), "reason", reason),
                        actorEmail
                );
                enqueuePaymentFailedOutbox(latest, reason);
            }
            return new OutcomeResolution(loadPaymentResponse(latest, false), false,
                    latest.getId(), latest.getTransactionReference(), null, null);
        }

        boolean simDup = result.duplicateCallbackSimulated();

        switch (result.outcome()) {
            case PENDING -> {
                int updated = paymentRepository.markPaymentPendingConditionally(paymentId, null, now);
                Payment saved = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
                if (updated == 1) {
                    saved.setGatewayTransactionId(result.gatewayTransactionId());
                    saved.setGatewayResponse(result.rawResponse());
                    saved = paymentRepository.saveAndFlush(saved);
                    recordPaymentEvent(
                            saved,
                            "PAYMENT_PROCESSING",
                            PaymentStatus.INITIATED.name(),
                            PaymentStatus.PENDING.name(),
                            Map.of("gatewayTransactionId", nullToEmpty(result.gatewayTransactionId()),
                                    "processingTimeMs", result.processingTimeMs()),
                            actorEmail
                    );
                }
                return new OutcomeResolution(loadPaymentResponse(saved, false), simDup,
                        saved.getId(), saved.getTransactionReference(), saved.getGatewayTransactionId(), CallbackStatus.SUCCESS);
            }
            case FAILED -> {
                int updated = paymentRepository.failPaymentConditionally(paymentId, result.failureReason(), now);
                Payment saved = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
                if (updated == 1) {
                    saved.setGatewayTransactionId(result.gatewayTransactionId());
                    saved.setGatewayResponse(result.rawResponse());
                    saved = paymentRepository.saveAndFlush(saved);
                    recordPaymentEvent(
                            saved,
                            "PAYMENT_FAILED",
                            PaymentStatus.INITIATED.name(),
                            PaymentStatus.FAILED.name(),
                            Map.of("gatewayTransactionId", nullToEmpty(result.gatewayTransactionId()),
                                    "failureReason", nullToEmpty(result.failureReason()),
                                    "processingTimeMs", result.processingTimeMs()),
                            actorEmail
                    );
                    enqueuePaymentFailedOutbox(saved, result.failureReason());
                }
                return new OutcomeResolution(loadPaymentResponse(saved, false), simDup,
                        saved.getId(), saved.getTransactionReference(), saved.getGatewayTransactionId(), CallbackStatus.FAILED);
            }
            case SUCCESS -> {
                OutcomeResolution settled = settleSuccessfulPaymentConditionallyTx(
                        paymentId,
                        PaymentStatus.INITIATED,
                        reservationId,
                        bookingId,
                        result.gatewayTransactionId(),
                        result.rawResponse(),
                        null,
                        now,
                        "PAYMENT_SUCCEEDED",
                        actorEmail
                );
                return new OutcomeResolution(
                        settled.response(),
                        simDup,
                        paymentId,
                        existing.getTransactionReference(),
                        result.gatewayTransactionId(),
                        CallbackStatus.SUCCESS
                );
            }
        }

        throw new IllegalStateException("Unsupported gateway outcome: " + result.outcome());
    }

    private OutcomeResolution applyCallbackTx(Long paymentId, PaymentCallbackRequest request, String actor) {
        Payment existing = paymentRepository.findByIdWithDetails(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));

        if (request.transactionReference() != null && !request.transactionReference().isBlank()
                && !Objects.equals(request.transactionReference(), existing.getTransactionReference())) {
            throw new IllegalArgumentException("Callback transactionReference '%s' does not match payment '%s'"
                    .formatted(request.transactionReference(), existing.getTransactionReference()));
        }

        PaymentStatus targetStatus = (request.status() == CallbackStatus.SUCCESS)
                ? PaymentStatus.SUCCESS
                : PaymentStatus.FAILED;

        if (existing.getStatus() == targetStatus) {
            return handleDuplicateCallbackNoOp(existing, request, targetStatus, actor);
        }

        PaymentStatus previousStatus = existing.getStatus();
        StateTransitionEnforcer.validatePaymentTransition(previousStatus, targetStatus, paymentId);

        Instant now = Instant.now();

        if (targetStatus == PaymentStatus.FAILED) {
            String reason = (request.failureReason() != null && !request.failureReason().isBlank())
                    ? request.failureReason()
                    : "Payment failed via gateway callback";

            int updated = paymentRepository.failPaymentConditionally(paymentId, reason, now);
            if (updated == 0) {
                Payment latest = paymentRepository.findByIdWithDetails(paymentId)
                        .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));
                if (latest.getStatus() == PaymentStatus.FAILED) {
                    return handleDuplicateCallbackNoOp(latest, request, PaymentStatus.FAILED, actor);
                }
                StateTransitionEnforcer.validatePaymentTransition(latest.getStatus(), PaymentStatus.FAILED, paymentId);
            }

            Payment saved = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
            applyGatewayMetadataIfPresent(saved, request.gatewayTransactionId(), request.rawPayload(), now);
            saved = paymentRepository.saveAndFlush(saved);

            recordPaymentEvent(
                    saved,
                    "PAYMENT_CALLBACK_RECEIVED",
                    previousStatus.name(),
                    PaymentStatus.FAILED.name(),
                    Map.of("callbackStatus", "FAILED", "failureReason", reason),
                    actor
            );
            recordPaymentEvent(
                    saved,
                    "PAYMENT_FAILED",
                    previousStatus.name(),
                    PaymentStatus.FAILED.name(),
                    Map.of("failureReason", reason, "source", "CALLBACK"),
                    actor
            );
            enqueuePaymentFailedOutbox(saved, reason);

            return new OutcomeResolution(loadPaymentResponse(saved, false), false,
                    saved.getId(), saved.getTransactionReference(), saved.getGatewayTransactionId(), null);
        }

        Long reservationId = existing.getReservation().getId();
        Long bookingId = existing.getBooking() != null ? existing.getBooking().getId() : null;

        return settleSuccessfulPaymentConditionallyTx(
                paymentId,
                previousStatus,
                reservationId,
                bookingId,
                request.gatewayTransactionId(),
                request.rawPayload(),
                now,
                now,
                "PAYMENT_CALLBACK_RECEIVED",
                actor
        );
    }

    /**
     * Atomically transitions Payment -> SUCCESS, Reservation -> CONFIRMED, ShowSeats -> BOOKED,
     * and Booking -> CONFIRMED inside one short transaction using conditional UPDATEs and row counts.
     * Throws {@link CompensationRequiredException} (rolling back any partial confirmation) whenever
     * the reservation expired, seats were reassigned, or booking could not transition.
     */
    private OutcomeResolution settleSuccessfulPaymentConditionallyTx(
            Long paymentId,
            PaymentStatus previousStatus,
            Long reservationId,
            Long bookingId,
            String gatewayTxnId,
            String rawResponse,
            Instant callbackTime,
            Instant now,
            String sourceEventType,
            String actor
    ) {
        // 1. Conditional UPDATE on payments (Oracle row lock serializes concurrent callbacks here)
        int paymentUpdated = paymentRepository.confirmPaymentConditionally(paymentId, now);
        if (paymentUpdated == 0) {
            Payment latest = paymentRepository.findByIdWithDetails(paymentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));

            if (latest.getStatus() == PaymentStatus.SUCCESS) {
                log.info("Concurrent/duplicate callback lost atomic CAS on paymentId={} (already SUCCESS); returning no-op",
                        paymentId);
                recordPaymentEvent(
                        latest,
                        "PAYMENT_DUPLICATE_CALLBACK",
                        PaymentStatus.SUCCESS.name(),
                        PaymentStatus.SUCCESS.name(),
                        Map.of(
                                "transactionReference", latest.getTransactionReference(),
                                "gatewayTransactionId", nullToEmpty(gatewayTxnId),
                                "callbackStatus", PaymentStatus.SUCCESS.name(),
                                "duplicateIgnored", true
                        ),
                        actor
                );
                return new OutcomeResolution(loadPaymentResponse(latest, true), false,
                        latest.getId(), latest.getTransactionReference(), latest.getGatewayTransactionId(), null);
            }

            StateTransitionEnforcer.validatePaymentTransition(latest.getStatus(), PaymentStatus.SUCCESS, paymentId);
        }

        // 2. Conditional UPDATE on reservations (must still be HELD and unexpired)
        int resConfirmed = reservationRepository.confirmReservationConditionally(reservationId, now);
        if (resConfirmed == 0) {
            Reservation latestRes = reservationRepository.findById(reservationId).orElse(null);
            ReservationStatus resStatus = latestRes != null ? latestRes.getStatus() : null;
            Instant expiresAt = latestRes != null ? latestRes.getExpiresAt() : null;

            boolean expired = (resStatus == ReservationStatus.EXPIRED)
                    || (resStatus == ReservationStatus.HELD && expiresAt != null && expiresAt.isBefore(now));
            BookingStatus targetBookingStatus = expired ? BookingStatus.EXPIRED : BookingStatus.FAILED;

            String raceReason = "Reservation " + reservationId + " could not be confirmed (status: "
                    + resStatus + ", expiresAt: " + expiresAt + "); refund required.";
            log.warn("Payment settlement blocked for paymentId={}: {}", paymentId, raceReason);
            throw new CompensationRequiredException(raceReason, targetBookingStatus, expired);
        }

        // 3. Conditional UPDATE on show_seats (HELD/LOCKED -> BOOKED) with all-or-nothing row-count check
        long expectedSeats = reservationSeatRepository.countByReservationId(reservationId);
        int bookedSeats = showSeatRepository.bookSeatsForConfirmedReservation(reservationId, now);
        if (expectedSeats > 0 && bookedSeats != expectedSeats) {
            String reassignReason = "Seat reassignment detected for reservation %d: expected %d HELD seats, updated %d; refund required."
                    .formatted(reservationId, expectedSeats, bookedSeats);
            log.warn("Payment settlement blocked due to seat reassignment for paymentId={}: {}", paymentId, reassignReason);
            throw new CompensationRequiredException(reassignReason, BookingStatus.FAILED, false);
        }

        // 4. Conditional UPDATE on bookings (PENDING_PAYMENT -> CONFIRMED)
        if (bookingId != null) {
            int bookingUpdated = bookingRepository.confirmBookingConditionally(bookingId, now);
            if (bookingUpdated == 0) {
                String reason = "Booking %d is no longer in PENDING_PAYMENT state; refund required.".formatted(bookingId);
                throw new CompensationRequiredException(reason, BookingStatus.FAILED, false);
            }
        }

        // 5. Persist gateway metadata & audit events
        Payment savedPayment = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
        if (applyGatewayMetadataIfPresent(savedPayment, gatewayTxnId, rawResponse, callbackTime)) {
            savedPayment = paymentRepository.saveAndFlush(savedPayment);
        }

        if ("PAYMENT_CALLBACK_RECEIVED".equals(sourceEventType)) {
            recordPaymentEvent(
                    savedPayment,
                    "PAYMENT_CALLBACK_RECEIVED",
                    previousStatus.name(),
                    PaymentStatus.SUCCESS.name(),
                    Map.of("callbackStatus", "SUCCESS",
                            "gatewayTransactionId", nullToEmpty(savedPayment.getGatewayTransactionId())),
                    actor
            );
        } else if ("PAYMENT_RECONCILED".equals(sourceEventType)) {
            recordPaymentEvent(
                    savedPayment,
                    "PAYMENT_RECONCILED",
                    previousStatus.name(),
                    PaymentStatus.SUCCESS.name(),
                    Map.of("gatewayOutcome", "SUCCESS",
                            "gatewayTransactionId", nullToEmpty(savedPayment.getGatewayTransactionId())),
                    actor
            );
        }

        recordPaymentEvent(
                savedPayment,
                "PAYMENT_SUCCEEDED",
                previousStatus.name(),
                PaymentStatus.SUCCESS.name(),
                Map.of(
                        "transactionReference", savedPayment.getTransactionReference(),
                        "gatewayTransactionId", nullToEmpty(savedPayment.getGatewayTransactionId()),
                        "amount", savedPayment.getAmount(),
                        "currency", savedPayment.getCurrency()
                ),
                actor
        );

        Booking confirmedBooking = (bookingId != null)
                ? bookingRepository.findByIdWithDetails(bookingId).orElse(savedPayment.getBooking())
                : savedPayment.getBooking();

        if (confirmedBooking != null) {
            bookingService.recordBookingEvent(
                    confirmedBooking,
                    "PAYMENT_ATTACHED",
                    Map.of(
                            "paymentId", savedPayment.getId(),
                            "transactionReference", savedPayment.getTransactionReference(),
                            "amount", savedPayment.getAmount(),
                            "paymentMethod", savedPayment.getPaymentMethod().name()
                    ),
                    actor
            );
            bookingService.recordBookingEvent(
                    confirmedBooking,
                    "SEATS_CONFIRMED",
                    Map.of("reservationId", reservationId, "bookedSeatsCount", bookedSeats),
                    actor
            );
            bookingService.recordBookingEvent(
                    confirmedBooking,
                    "BOOKING_CONFIRMED",
                    Map.of("bookingReference", confirmedBooking.getBookingReference(), "paymentId", savedPayment.getId()),
                    actor
            );

            if (outboxService != null) {
                outboxService.enqueue("BOOKING", BookingConfirmed.of(
                        confirmedBooking.getId(),
                        confirmedBooking.getUser() != null ? confirmedBooking.getUser().getId() : null,
                        confirmedBooking.getTotalAmount(),
                        confirmedBooking.getBookingReference(),
                        confirmedBooking.getShow() != null ? confirmedBooking.getShow().getId() : null,
                        reservationId,
                        savedPayment.getTransactionReference()
                ));
            }
            if (metricsService != null) {
                metricsService.recordBookingConfirmed();
            }
        }

        log.info("Conditionally settled paymentId={} (txnRef={}): Booking {} CONFIRMED, Reservation {} CONFIRMED, {} seat(s) BOOKED",
                savedPayment.getId(), savedPayment.getTransactionReference(),
                confirmedBooking != null ? confirmedBooking.getBookingReference() : "N/A",
                reservationId, bookedSeats);

        return new OutcomeResolution(loadPaymentResponse(savedPayment, false), false,
                savedPayment.getId(), savedPayment.getTransactionReference(),
                savedPayment.getGatewayTransactionId(), null);
    }

    /**
     * Executes compensation after confirmation rollback:
     * 1) Marks Payment REFUND_REQUIRED & transitions Booking to EXPIRED/FAILED (if PENDING_PAYMENT)
     * 2) Calls MockPaymentGateway.refundPayment(...) outside any DB transaction
     * 3) Persists PaymentRefund ledger record & transitions Payment -> REFUNDED
     */
    private void executeCompensationOutsideLongTx(
            Long paymentId,
            Long bookingIdHint,
            String gatewayTxnId,
            String rawResponse,
            Instant callbackTime,
            CompensationRequiredException compEx,
            String actor
    ) {
        // Short Tx A: Move Booking -> EXPIRED/FAILED & Payment -> REFUND_REQUIRED
        executeInTx(false, () -> {
            Instant now = Instant.now();
            Payment payment = paymentRepository.findByIdWithDetails(paymentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));

            PaymentStatus prev = payment.getStatus();
            if (prev != PaymentStatus.REFUND_REQUIRED && prev != PaymentStatus.REFUNDED) {
                paymentRepository.markPaymentRefundRequiredConditionally(paymentId, compEx.getMessage(), now);
                payment = paymentRepository.findByIdWithDetails(paymentId).orElseThrow();
                if (applyGatewayMetadataIfPresent(payment, gatewayTxnId, rawResponse, callbackTime)) {
                    payment = paymentRepository.saveAndFlush(payment);
                }
                recordPaymentEvent(
                        payment,
                        "PAYMENT_REFUND_REQUIRED",
                        prev.name(),
                        PaymentStatus.REFUND_REQUIRED.name(),
                        Map.of("reason", compEx.getMessage(), "transactionReference", payment.getTransactionReference()),
                        actor
                );
            }

            Long targetBookingId = bookingIdHint != null
                    ? bookingIdHint
                    : (payment.getBooking() != null ? payment.getBooking().getId() : null);

            if (targetBookingId != null) {
                if (compEx.getTargetBookingStatus() == BookingStatus.EXPIRED) {
                    if (bookingRepository.expireBookingConditionally(targetBookingId, now) == 1) {
                        Booking expiredBooking = bookingRepository.findByIdWithDetails(targetBookingId).orElse(null);
                        if (expiredBooking != null) {
                            bookingService.recordBookingEvent(
                                    expiredBooking,
                                    "BOOKING_EXPIRED",
                                    Map.of("reason", compEx.getMessage(), "paymentId", paymentId),
                                    actor
                            );
                        }
                    }
                } else if (compEx.getTargetBookingStatus() == BookingStatus.FAILED) {
                    if (bookingRepository.failBookingConditionally(targetBookingId, now) == 1) {
                        Booking failedBooking = bookingRepository.findByIdWithDetails(targetBookingId).orElse(null);
                        if (failedBooking != null) {
                            bookingService.recordBookingEvent(
                                    failedBooking,
                                    "BOOKING_FAILED",
                                    Map.of("reason", compEx.getMessage(), "paymentId", paymentId),
                                    actor
                            );
                        }
                    }
                }
            }

            if (compEx.isExpireReservationIfHeld() && payment.getReservation() != null) {
                Long resId = payment.getReservation().getId();
                if (reservationRepository.expireReservationConditionally(resId, now) == 1) {
                    showSeatRepository.releaseSeatsForExpiredReservation(resId, now);
                }
            }
            return null;
        });

        // Step 2 & 3: Execute refund via gateway outside TX & record PaymentRefund + REFUNDED status
        executeRefundOutsideTx(paymentId, bookingIdHint, compEx.getMessage(), actor);
    }

    private OutcomeResolution handleDuplicateCallbackNoOp(
            Payment existing,
            PaymentCallbackRequest request,
            PaymentStatus targetStatus,
            String actor
    ) {
        log.info("Duplicate {} callback received for paymentId={} txnRef={} (already in {}). No-op returning same result.",
                targetStatus, existing.getId(), existing.getTransactionReference(), existing.getStatus());

        recordPaymentEvent(
                existing,
                "PAYMENT_DUPLICATE_CALLBACK",
                existing.getStatus().name(),
                existing.getStatus().name(),
                Map.of(
                        "transactionReference", existing.getTransactionReference(),
                        "gatewayTransactionId", nullToEmpty(request.gatewayTransactionId()),
                        "callbackStatus", targetStatus.name(),
                        "duplicateIgnored", true
                ),
                actor
        );

        return new OutcomeResolution(loadPaymentResponse(existing, true), false,
                existing.getId(), existing.getTransactionReference(), existing.getGatewayTransactionId(), null);
    }

    private boolean applyGatewayMetadataIfPresent(
            Payment payment,
            String gatewayTxnId,
            String rawResponse,
            Instant callbackTime
    ) {
        boolean modified = false;
        if (gatewayTxnId != null && !gatewayTxnId.isBlank()
                && !Objects.equals(gatewayTxnId, payment.getGatewayTransactionId())) {
            payment.setGatewayTransactionId(gatewayTxnId);
            modified = true;
        }
        if (rawResponse != null && !rawResponse.isBlank()
                && !Objects.equals(rawResponse, payment.getGatewayResponse())) {
            payment.setGatewayResponse(rawResponse);
            modified = true;
        }
        if (callbackTime != null && payment.getCallbackReceivedAt() == null) {
            payment.setCallbackReceivedAt(callbackTime);
            modified = true;
        }
        return modified;
    }

    private void scheduleSimulatedDuplicateCallbacks(
            Long paymentId,
            String transactionReference,
            String gatewayTransactionId,
            CallbackStatus status
    ) {
        long delayMs = Math.max(10L, mockGatewayProperties.getCallbackDelayMs());
        CallbackStatus effectiveStatus = status != null ? status : CallbackStatus.SUCCESS;
        PaymentCallbackRequest cbRequest = new PaymentCallbackRequest(
                effectiveStatus,
                transactionReference,
                gatewayTransactionId,
                effectiveStatus == CallbackStatus.FAILED ? "Simulated duplicate failure callback" : null,
                "{\"simulatedDuplicateCallback\":true}"
        );

        var delayedExec = CompletableFuture.delayedExecutor(delayMs, TimeUnit.MILLISECONDS);
        CompletableFuture<Void> cb1 = CompletableFuture.runAsync(() -> {
            try {
                processCallback(paymentId, cbRequest, "MOCK_GATEWAY_WEBHOOK_1");
            } catch (Exception e) {
                log.debug("Simulated duplicate callback #1 completed with notice: {}", e.getMessage());
            }
        }, delayedExec);

        CompletableFuture<Void> cb2 = CompletableFuture.runAsync(() -> {
            try {
                processCallback(paymentId, cbRequest, "MOCK_GATEWAY_WEBHOOK_2");
            } catch (Exception e) {
                log.debug("Simulated duplicate callback #2 completed with notice: {}", e.getMessage());
            }
        }, delayedExec);

        CompletableFuture.allOf(cb1, cb2);
    }

    private PaymentResponse loadPaymentResponse(Payment payment, boolean duplicateCallbackIgnored) {
        Payment hydrated = paymentRepository.findByIdWithDetails(payment.getId()).orElse(payment);
        List<PaymentEvent> events = paymentEventRepository.findByPaymentIdOrderByCreatedAtAsc(payment.getId());
        return paymentMapper.toResponse(hydrated, events, duplicateCallbackIgnored);
    }

    private <T> T executeInTx(boolean readOnly, java.util.function.Supplier<T> action) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        template.setReadOnly(readOnly);
        return template.execute(status -> action.get());
    }

    private void validateOwnershipOrAdmin(Payment payment, Authentication authentication) {
        if (isAdmin(authentication)) {
            return;
        }
        String email = authentication.getName();
        String ownerEmail = null;
        if (payment.getUser() != null) {
            ownerEmail = payment.getUser().getEmail();
        } else if (payment.getBooking() != null && payment.getBooking().getUser() != null) {
            ownerEmail = payment.getBooking().getUser().getEmail();
        }
        if (ownerEmail == null || !Objects.equals(ownerEmail, email)) {
            log.warn("Access denied on payment {}: principal {} is not owner",
                    payment.getId(), LogMaskingUtils.maskEmail(email));
            throw new AccessDeniedException("You are not authorized to access this payment");
        }
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_" + UserRole.ADMIN.name())
                        || a.getAuthority().equals(UserRole.ADMIN.name()));
    }

    private String generateTransactionReference() {
        return "TXN-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private String nullToEmpty(String value) {
        return value != null ? value : "";
    }

    private void enqueuePaymentFailedOutbox(Payment payment, String failureReason) {
        if (metricsService != null) {
            metricsService.recordPaymentFailure();
        }
        if (outboxService != null && payment != null && payment.getBooking() != null) {
            outboxService.enqueue("BOOKING", PaymentFailed.of(
                    payment.getBooking().getId(),
                    payment.getUser() != null ? payment.getUser().getId() : null,
                    payment.getAmount(),
                    payment.getId(),
                    payment.getTransactionReference(),
                    payment.getAttemptNumber(),
                    failureReason
            ));
        }
    }
}
