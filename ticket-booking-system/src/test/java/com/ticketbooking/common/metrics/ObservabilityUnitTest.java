package com.ticketbooking.common.metrics;

import com.ticketbooking.config.CorrelationIdFilter;
import com.ticketbooking.messaging.outbox.OutboxEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("Task 27: CorrelationIdFilter MDC & BookingMetricsService Unit Tests")
class ObservabilityUnitTest {

    @Test
    @DisplayName("1. CorrelationIdFilter propagates sanitized header into MDC and cleans up after request")
    void shouldPopulateAndClearMdcCorrelationId() throws Exception {
        CorrelationIdFilter filter = new CorrelationIdFilter();

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/reservations");
        req.addHeader(CorrelationIdFilter.CORRELATION_ID_HEADER, "req-trace-12345");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<String> insideMdc = new AtomicReference<>();
        FilterChain chain = (request, response) -> insideMdc.set(MDC.get(CorrelationIdFilter.MDC_CORRELATION_ID));

        filter.doFilter(req, res, chain);

        assertThat(insideMdc.get()).isEqualTo("req-trace-12345");
        assertThat(res.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER)).isEqualTo("req-trace-12345");
        assertThat(MDC.get(CorrelationIdFilter.MDC_CORRELATION_ID)).isNull();
        assertThat(MDC.get(CorrelationIdFilter.MDC_METHOD)).isNull();
        assertThat(MDC.get(CorrelationIdFilter.MDC_PATH)).isNull();
    }

    @Test
    @DisplayName("2. CorrelationIdFilter rejects unsafe CRLF characters and generates fresh UUID")
    void shouldRejectUnsafeCorrelationIdAndGenerateUuid() throws Exception {
        CorrelationIdFilter filter = new CorrelationIdFilter();

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/shows");
        req.addHeader(CorrelationIdFilter.CORRELATION_ID_HEADER, "bad\r\ninjection");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, (request, response) -> {});

        String returned = res.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER);
        assertThat(returned).isNotBlank().doesNotContain("\r").doesNotContain("\n").hasSize(36);
    }

    @Test
    @DisplayName("3. BookingMetricsService registers and updates all 7 custom Micrometer meters")
    void shouldRecordAllCustomMicrometerMetrics() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        when(outboxRepo.countByPublishedAtIsNull()).thenReturn(7L);

        BookingMetricsService metrics = new BookingMetricsService(registry, outboxRepo);

        metrics.recordReservationAttempt();
        metrics.recordReservationAttempt();
        metrics.recordReservationConflict();
        metrics.recordReservationsExpired(3);
        metrics.recordBookingConfirmed();
        metrics.recordPaymentFailure();
        Timer.Sample sample = metrics.startTimer();
        metrics.recordExpiryBatchDuration(sample);

        Counter attempts = registry.find(BookingMetricsService.METRIC_RESERVATION_ATTEMPTS).counter();
        Counter conflicts = registry.find(BookingMetricsService.METRIC_RESERVATION_CONFLICTS).counter();
        Counter expired = registry.find(BookingMetricsService.METRIC_RESERVATIONS_EXPIRED).counter();
        Counter confirmed = registry.find(BookingMetricsService.METRIC_BOOKINGS_CONFIRMED).counter();
        Counter failures = registry.find(BookingMetricsService.METRIC_PAYMENT_FAILURES).counter();
        Gauge outboxPending = registry.find(BookingMetricsService.METRIC_OUTBOX_PENDING_COUNT).gauge();
        Timer expiryTimer = registry.find(BookingMetricsService.METRIC_EXPIRY_BATCH_DURATION).timer();

        assertThat(attempts).isNotNull();
        assertThat(attempts.count()).isEqualTo(2.0);
        assertThat(conflicts).isNotNull();
        assertThat(conflicts.count()).isEqualTo(1.0);
        assertThat(expired).isNotNull();
        assertThat(expired.count()).isEqualTo(3.0);
        assertThat(confirmed).isNotNull();
        assertThat(confirmed.count()).isEqualTo(1.0);
        assertThat(failures).isNotNull();
        assertThat(failures.count()).isEqualTo(1.0);
        assertThat(outboxPending).isNotNull();
        assertThat(outboxPending.value()).isEqualTo(7.0);
        assertThat(expiryTimer).isNotNull();
        assertThat(expiryTimer.count()).isEqualTo(1L);
    }
}
