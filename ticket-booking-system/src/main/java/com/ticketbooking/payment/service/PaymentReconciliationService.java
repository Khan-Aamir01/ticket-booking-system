package com.ticketbooking.payment.service;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.payment.config.PaymentReconciliationProperties;
import com.ticketbooking.payment.entity.Payment;
import com.ticketbooking.payment.entity.PaymentStatus;
import com.ticketbooking.payment.gateway.PaymentGateway;
import com.ticketbooking.payment.gateway.PaymentGatewayStatusResult;
import com.ticketbooking.payment.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Scheduled reconciliation job that detects payments stuck in PENDING past a configurable timeout,
 * queries the external PaymentGateway OUTSIDE any DB transaction for the authoritative status,
 * and applies settlement or compensation cleanly.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentReconciliationService {

    private final PaymentRepository paymentRepository;
    private final PaymentGateway paymentGateway;
    private final PaymentService paymentService;
    private final PaymentReconciliationProperties reconciliationProperties;
    private final PlatformTransactionManager transactionManager;

    private record StuckPaymentRef(Long paymentId, String transactionReference, String gatewayTransactionId) {}

    @Scheduled(fixedDelayString = "${payment.reconciliation.fixed-delay-ms:15000}")
    public void scheduledReconcileStuckPayments() {
        if (!reconciliationProperties.isEnabled()) {
            log.trace("Payment reconciliation job disabled by configuration");
            return;
        }
        try {
            int reconciled = reconcileStuckBatch();
            if (reconciled > 0) {
                log.info("Payment reconciliation sweep completed: reconciled {} stuck PENDING payment(s)", reconciled);
            }
        } catch (Exception ex) {
            log.error("Unexpected error in scheduled payment reconciliation sweep: {}", ex.getMessage(), ex);
        }
    }

    /**
     * Finds payments stuck in PENDING older than {@code pendingTimeout} in bounded batches
     * and reconciles each with the payment gateway outside any long DB transaction.
     */
    public int reconcileStuckBatch() {
        Instant cutoff = Instant.now().minus(reconciliationProperties.getPendingTimeout());
        int batchSize = reconciliationProperties.getBatchSize();

        TransactionTemplate readTx = new TransactionTemplate(transactionManager);
        readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        readTx.setReadOnly(true);

        List<StuckPaymentRef> candidates = readTx.execute(status -> {
            List<Long> ids = paymentRepository.findStuckPendingPaymentIds(
                    PaymentStatus.PENDING, cutoff, PageRequest.of(0, batchSize));
            return ids.stream()
                    .map(id -> paymentRepository.findById(id)
                            .map(p -> new StuckPaymentRef(p.getId(), p.getTransactionReference(), p.getGatewayTransactionId()))
                            .orElse(null))
                    .filter(java.util.Objects::nonNull)
                    .toList();
        });

        if (candidates == null || candidates.isEmpty()) {
            return 0;
        }

        log.info("Found {} stuck PENDING payment(s) past timeout cutoff {} to reconcile", candidates.size(), cutoff);

        int processedCount = 0;
        for (StuckPaymentRef ref : candidates) {
            try {
                // External gateway query MUST execute outside any DB transaction
                if (TransactionSynchronizationManager.isActualTransactionActive()) {
                    throw new IllegalStateException("Reconciliation gateway query called inside an active transaction!");
                }

                PaymentGatewayStatusResult gwStatus = paymentGateway.queryPaymentStatus(
                        ref.transactionReference(), ref.gatewayTransactionId());

                paymentService.reconcilePaymentStatus(ref.paymentId(), gwStatus, "PAYMENT_RECONCILIATION_JOB");
                processedCount++;
            } catch (InvalidStateException ise) {
                // E.g. payment succeeded at gateway after reservation expired -> compensated & marked REFUND_REQUIRED/REFUNDED
                log.warn("Reconciliation triggered compensation for paymentId={}: {}", ref.paymentId(), ise.getMessage());
                processedCount++;
            } catch (Exception ex) {
                log.error("Failed to reconcile stuck paymentId={}: {}", ref.paymentId(), ex.getMessage(), ex);
            }
        }

        return processedCount;
    }
}
