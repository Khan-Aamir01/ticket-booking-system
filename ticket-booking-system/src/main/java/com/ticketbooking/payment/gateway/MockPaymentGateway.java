package com.ticketbooking.payment.gateway;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Configurable MockPaymentGateway simulating real-world external payment rails without real money:
 * <ul>
 *   <li><b>SUCCESS:</b> Authorizes and captures immediately</li>
 *   <li><b>FAILURE:</b> Declines with configurable failure reason</li>
 *   <li><b>PENDING:</b> Accepts payment asynchronously awaiting webhook callback</li>
 *   <li><b>LOST_RESPONSE:</b> Simulates wire timeout / dropped HTTP response (throws {@link PaymentGatewayTimeoutException})</li>
 *   <li><b>Delay:</b> Simulates configurable network latency (ms)</li>
 *   <li><b>Duplicate Callback:</b> Flags/triggers duplicate webhook deliveries</li>
 *   <li><b>Reconciliation Query:</b> Tracks true underlying status for PENDING / LOST_RESPONSE transactions</li>
 *   <li><b>Refunds:</b> Simulates compensation and cancellation refunds</li>
 * </ul>
 */
@Slf4j
@Component
public class MockPaymentGateway implements PaymentGateway {

    public static final String PROVIDER_NAME = "MOCK_GATEWAY";

    public enum SimulationMode {
        SUCCESS,
        FAILURE,
        PENDING,
        LOST_RESPONSE
    }

    public record EffectiveConfig(
            SimulationMode mode,
            long delayMs,
            boolean duplicateCallback,
            String failureReason,
            long callbackDelayMs
    ) {}

    private final MockPaymentGatewayProperties properties;

    private volatile SimulationMode mode;
    private volatile long delayMs;
    private volatile boolean duplicateCallback;
    private volatile String failureReason;
    private volatile long callbackDelayMs;
    private volatile PaymentGatewayResult.GatewayOutcome defaultReconciliationOutcome =
            PaymentGatewayResult.GatewayOutcome.SUCCESS;
    private volatile boolean refundShouldFail = false;

    private final AtomicInteger invocationCount = new AtomicInteger(0);
    private final AtomicInteger refundInvocationCount = new AtomicInteger(0);
    private final ConcurrentHashMap<String, PaymentGatewayResult.GatewayOutcome> trueStatusRegistry =
            new ConcurrentHashMap<>();

    public MockPaymentGateway(MockPaymentGatewayProperties properties) {
        this.properties = properties;
        reset();
    }

    /**
     * Resets runtime overrides, counters, and simulated status registry back to defaults.
     */
    public void reset() {
        this.mode = properties.getMode() != null ? properties.getMode() : SimulationMode.SUCCESS;
        this.delayMs = Math.max(0L, properties.getDelayMs());
        this.duplicateCallback = properties.isDuplicateCallback();
        this.failureReason = properties.getFailureReason() != null
                ? properties.getFailureReason()
                : "Mock gateway declined payment";
        this.callbackDelayMs = Math.max(0L, properties.getCallbackDelayMs());
        this.defaultReconciliationOutcome = PaymentGatewayResult.GatewayOutcome.SUCCESS;
        this.refundShouldFail = false;
        this.invocationCount.set(0);
        this.refundInvocationCount.set(0);
        this.trueStatusRegistry.clear();
    }

    public int getInvocationCount() {
        return invocationCount.get();
    }

    public int getRefundInvocationCount() {
        return refundInvocationCount.get();
    }

    public void resetInvocationCount() {
        invocationCount.set(0);
        refundInvocationCount.set(0);
    }

    public void configure(SimulationMode mode, long delayMs, boolean duplicateCallback, String failureReason) {
        if (mode != null) {
            this.mode = mode;
        }
        this.delayMs = Math.max(0L, delayMs);
        this.duplicateCallback = duplicateCallback;
        if (failureReason != null && !failureReason.isBlank()) {
            this.failureReason = failureReason;
        }
    }

    public void setMode(SimulationMode mode) {
        this.mode = mode != null ? mode : SimulationMode.SUCCESS;
    }

    public void setDelayMs(long delayMs) {
        this.delayMs = Math.max(0L, delayMs);
    }

    public void setDuplicateCallback(boolean duplicateCallback) {
        this.duplicateCallback = duplicateCallback;
    }

    public void setFailureReason(String failureReason) {
        this.failureReason = failureReason;
    }

    public void setCallbackDelayMs(long callbackDelayMs) {
        this.callbackDelayMs = Math.max(0L, callbackDelayMs);
    }

    public void setDefaultReconciliationOutcome(PaymentGatewayResult.GatewayOutcome outcome) {
        this.defaultReconciliationOutcome = outcome != null ? outcome : PaymentGatewayResult.GatewayOutcome.SUCCESS;
    }

    public void setRefundShouldFail(boolean refundShouldFail) {
        this.refundShouldFail = refundShouldFail;
    }

    public void registerTrueStatus(String transactionReference, PaymentGatewayResult.GatewayOutcome trueOutcome) {
        if (transactionReference != null && trueOutcome != null) {
            trueStatusRegistry.put(transactionReference, trueOutcome);
        }
    }

    public EffectiveConfig resolveEffectiveConfig() {
        MockPaymentContextHolder.OverrideConfig override = MockPaymentContextHolder.get();
        SimulationMode effectiveMode = (override != null && override.mode() != null) ? override.mode() : this.mode;
        long effectiveDelay = (override != null && override.delayMs() != null) ? override.delayMs() : this.delayMs;
        boolean effectiveDup = (override != null && override.duplicateCallback() != null)
                ? override.duplicateCallback()
                : this.duplicateCallback;
        String effectiveReason = (override != null && override.failureReason() != null && !override.failureReason().isBlank())
                ? override.failureReason()
                : this.failureReason;

        return new EffectiveConfig(effectiveMode, effectiveDelay, effectiveDup, effectiveReason, this.callbackDelayMs);
    }

    @Override
    public String getProviderName() {
        return PROVIDER_NAME;
    }

    @Override
    public PaymentGatewayResult initiatePayment(PaymentGatewayRequest request) {
        invocationCount.incrementAndGet();
        long startNanos = System.nanoTime();
        EffectiveConfig config = resolveEffectiveConfig();

        log.info("MockPaymentGateway processing txnRef={} amount={} {} method={} mode={} delayMs={} dupCallback={}",
                request.transactionReference(), request.amount(), request.currency(),
                request.paymentMethod(), config.mode(), config.delayMs(), config.duplicateCallback());

        simulateDelay(config.delayMs(), request.transactionReference());

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        String gatewayTxnId = "MOCK-GTW-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();

        switch (config.mode()) {
            case LOST_RESPONSE -> {
                // Gateway actually recorded a true status internally (default SUCCESS), but wire response was lost
                trueStatusRegistry.putIfAbsent(request.transactionReference(), this.defaultReconciliationOutcome);
                log.warn("MockPaymentGateway simulating LOST_RESPONSE (network timeout) for txnRef={}",
                        request.transactionReference());
                throw new PaymentGatewayTimeoutException(
                        "Simulated lost response / read timeout from MockPaymentGateway for txnRef: "
                                + request.transactionReference());
            }
            case FAILURE -> {
                trueStatusRegistry.put(request.transactionReference(), PaymentGatewayResult.GatewayOutcome.FAILED);
                String raw = String.format(
                        "{\"provider\":\"%s\",\"status\":\"DECLINED\",\"txnRef\":\"%s\",\"gatewayTxnId\":\"%s\",\"reason\":\"%s\",\"timestamp\":\"%s\"}",
                        PROVIDER_NAME, request.transactionReference(), gatewayTxnId, config.failureReason(), Instant.now());
                log.info("MockPaymentGateway declined payment txnRef={} reason={}",
                        request.transactionReference(), config.failureReason());
                return new PaymentGatewayResult(
                        PaymentGatewayResult.GatewayOutcome.FAILED,
                        gatewayTxnId,
                        "Payment declined by mock gateway",
                        config.failureReason(),
                        raw,
                        elapsedMs,
                        config.duplicateCallback()
                );
            }
            case PENDING -> {
                trueStatusRegistry.putIfAbsent(request.transactionReference(), this.defaultReconciliationOutcome);
                String raw = String.format(
                        "{\"provider\":\"%s\",\"status\":\"PENDING_CALLBACK\",\"txnRef\":\"%s\",\"gatewayTxnId\":\"%s\",\"timestamp\":\"%s\"}",
                        PROVIDER_NAME, request.transactionReference(), gatewayTxnId, Instant.now());
                log.info("MockPaymentGateway accepted payment asynchronously (PENDING callback) txnRef={} gatewayTxnId={}",
                        request.transactionReference(), gatewayTxnId);
                return new PaymentGatewayResult(
                        PaymentGatewayResult.GatewayOutcome.PENDING,
                        gatewayTxnId,
                        "Payment accepted for asynchronous processing; awaiting callback",
                        null,
                        raw,
                        elapsedMs,
                        config.duplicateCallback()
                );
            }
            case SUCCESS -> {
                trueStatusRegistry.put(request.transactionReference(), PaymentGatewayResult.GatewayOutcome.SUCCESS);
                String raw = String.format(
                        "{\"provider\":\"%s\",\"status\":\"CAPTURED\",\"txnRef\":\"%s\",\"gatewayTxnId\":\"%s\",\"amount\":%s,\"currency\":\"%s\",\"timestamp\":\"%s\"}",
                        PROVIDER_NAME, request.transactionReference(), gatewayTxnId, request.amount(), request.currency(), Instant.now());
                log.info("MockPaymentGateway captured payment successfully txnRef={} gatewayTxnId={}",
                        request.transactionReference(), gatewayTxnId);
                return new PaymentGatewayResult(
                        PaymentGatewayResult.GatewayOutcome.SUCCESS,
                        gatewayTxnId,
                        "Payment captured successfully by mock gateway",
                        null,
                        raw,
                        elapsedMs,
                        config.duplicateCallback()
                );
            }
        }

        throw new IllegalStateException("Unhandled MockPaymentGateway mode: " + config.mode());
    }

    @Override
    public PaymentGatewayStatusResult queryPaymentStatus(String transactionReference, String gatewayTransactionId) {
        EffectiveConfig config = resolveEffectiveConfig();
        simulateDelay(Math.min(config.delayMs(), 200L), transactionReference);

        PaymentGatewayResult.GatewayOutcome trueOutcome =
                trueStatusRegistry.getOrDefault(transactionReference, this.defaultReconciliationOutcome);
        String resolvedGtwId = (gatewayTransactionId != null && !gatewayTransactionId.isBlank())
                ? gatewayTransactionId
                : "MOCK-RECON-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();

        String raw = String.format(
                "{\"provider\":\"%s\",\"query\":\"RECONCILIATION\",\"txnRef\":\"%s\",\"gatewayTxnId\":\"%s\",\"trueOutcome\":\"%s\",\"timestamp\":\"%s\"}",
                PROVIDER_NAME, transactionReference, resolvedGtwId, trueOutcome, Instant.now());

        log.info("MockPaymentGateway reconciliation status query txnRef={} -> trueOutcome={}",
                transactionReference, trueOutcome);

        return new PaymentGatewayStatusResult(
                trueOutcome,
                resolvedGtwId,
                trueOutcome == PaymentGatewayResult.GatewayOutcome.FAILED ? this.failureReason : null,
                raw
        );
    }

    @Override
    public PaymentRefundResult refundPayment(PaymentRefundRequest request) {
        refundInvocationCount.incrementAndGet();
        EffectiveConfig config = resolveEffectiveConfig();
        simulateDelay(Math.min(config.delayMs(), 200L), request.refundReference());

        if (refundShouldFail) {
            String failMsg = "Mock gateway temporarily unable to process refund";
            String raw = String.format(
                    "{\"provider\":\"%s\",\"refundRef\":\"%s\",\"status\":\"REFUND_FAILED\",\"reason\":\"%s\"}",
                    PROVIDER_NAME, request.refundReference(), failMsg);
            log.warn("MockPaymentGateway refund failed for refundRef={}", request.refundReference());
            return new PaymentRefundResult(false, null, failMsg, raw);
        }

        String gatewayRefundId = "MOCK-RFD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        String raw = String.format(
                "{\"provider\":\"%s\",\"refundRef\":\"%s\",\"gatewayRefundId\":\"%s\",\"originalTxnRef\":\"%s\",\"amount\":%s,\"currency\":\"%s\",\"status\":\"REFUNDED\",\"timestamp\":\"%s\"}",
                PROVIDER_NAME, request.refundReference(), gatewayRefundId,
                request.originalTransactionReference(), request.amount(), request.currency(), Instant.now());

        log.info("MockPaymentGateway executed refund refundRef={} gatewayRefundId={} amount={} {}",
                request.refundReference(), gatewayRefundId, request.amount(), request.currency());

        return new PaymentRefundResult(true, gatewayRefundId, null, raw);
    }

    private void simulateDelay(long ms, String ref) {
        if (ms > 0) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new PaymentGatewayTimeoutException(
                        "Payment gateway call interrupted during simulated delay for ref: " + ref, ie);
            }
        }
    }
}
