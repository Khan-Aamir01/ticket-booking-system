package com.ticketbooking.payment.gateway;

import com.ticketbooking.payment.entity.PaymentMethod;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Task 19: MockPaymentGateway Configurable Behaviors Unit Tests")
class MockPaymentGatewayUnitTest {

    private MockPaymentGatewayProperties properties;
    private MockPaymentGateway gateway;
    private PaymentGatewayRequest sampleRequest;

    @BeforeEach
    void setUp() {
        properties = new MockPaymentGatewayProperties();
        gateway = new MockPaymentGateway(properties);
        sampleRequest = new PaymentGatewayRequest(
                10L,
                "TXN-1234567890AB",
                20L,
                "BKG-ABCDEF1234",
                BigDecimal.valueOf(500.00),
                "INR",
                PaymentMethod.CARD,
                "idem-key-1"
        );
    }

    @AfterEach
    void tearDown() {
        MockPaymentContextHolder.clear();
        gateway.reset();
    }

    @Test
    @DisplayName("1. Default SUCCESS mode captures payment immediately")
    void shouldReturnSuccessWhenConfiguredSuccess() {
        gateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 0, false, null);

        PaymentGatewayResult result = gateway.initiatePayment(sampleRequest);

        assertThat(result.outcome()).isEqualTo(PaymentGatewayResult.GatewayOutcome.SUCCESS);
        assertThat(result.gatewayTransactionId()).startsWith("MOCK-GTW-");
        assertThat(result.failureReason()).isNull();
        assertThat(result.duplicateCallbackSimulated()).isFalse();
    }

    @Test
    @DisplayName("2. FAILURE mode declines payment with configurable reason")
    void shouldReturnFailureWithCustomReason() {
        gateway.configure(MockPaymentGateway.SimulationMode.FAILURE, 0, false, "Card expired");

        PaymentGatewayResult result = gateway.initiatePayment(sampleRequest);

        assertThat(result.outcome()).isEqualTo(PaymentGatewayResult.GatewayOutcome.FAILED);
        assertThat(result.failureReason()).isEqualTo("Card expired");
        assertThat(result.rawResponse()).contains("DECLINED");
    }

    @Test
    @DisplayName("3. DELAY configuration enforces artificial network latency")
    void shouldRespectConfiguredDelayMs() {
        gateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 120L, false, null);

        long start = System.currentTimeMillis();
        PaymentGatewayResult result = gateway.initiatePayment(sampleRequest);
        long elapsed = System.currentTimeMillis() - start;

        assertThat(result.outcome()).isEqualTo(PaymentGatewayResult.GatewayOutcome.SUCCESS);
        assertThat(elapsed).isGreaterThanOrEqualTo(100L);
        assertThat(result.processingTimeMs()).isGreaterThanOrEqualTo(100L);
    }

    @Test
    @DisplayName("4. LOST_RESPONSE mode throws PaymentGatewayTimeoutException")
    void shouldThrowTimeoutExceptionWhenResponseIsLost() {
        gateway.configure(MockPaymentGateway.SimulationMode.LOST_RESPONSE, 0, false, null);

        assertThatThrownBy(() -> gateway.initiatePayment(sampleRequest))
                .isInstanceOf(PaymentGatewayTimeoutException.class)
                .hasMessageContaining("Simulated lost response");
    }

    @Test
    @DisplayName("5. DUPLICATE_CALLBACK and ThreadLocal header overrides take precedence cleanly")
    void shouldApplyPerRequestContextOverrideAndFlagDuplicateCallback() {
        gateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 0, false, null);
        MockPaymentContextHolder.set(new MockPaymentContextHolder.OverrideConfig(
                MockPaymentGateway.SimulationMode.PENDING, 10L, true, null
        ));

        PaymentGatewayResult result = gateway.initiatePayment(sampleRequest);

        assertThat(result.outcome()).isEqualTo(PaymentGatewayResult.GatewayOutcome.PENDING);
        assertThat(result.duplicateCallbackSimulated()).isTrue();
    }
}
