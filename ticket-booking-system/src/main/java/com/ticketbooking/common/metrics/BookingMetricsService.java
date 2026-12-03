package com.ticketbooking.common.metrics;

import com.ticketbooking.messaging.outbox.OutboxEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Centralized Micrometer custom business & operational metrics for load testing
 * and production observability, exposed via Spring Boot Actuator ({@code /actuator/metrics}).
 */
@Slf4j
@Service
public class BookingMetricsService {

    public static final String METRIC_RESERVATION_ATTEMPTS = "reservation_attempts";
    public static final String METRIC_RESERVATION_CONFLICTS = "reservation_conflicts";
    public static final String METRIC_RESERVATIONS_EXPIRED = "reservations_expired";
    public static final String METRIC_BOOKINGS_CONFIRMED = "bookings_confirmed";
    public static final String METRIC_PAYMENT_FAILURES = "payment_failures";
    public static final String METRIC_OUTBOX_PENDING_COUNT = "outbox_pending_count";
    public static final String METRIC_EXPIRY_BATCH_DURATION = "reservation_expiry_batch_duration";

    private final MeterRegistry meterRegistry;
    private final Counter reservationAttemptsCounter;
    private final Counter reservationConflictsCounter;
    private final Counter reservationsExpiredCounter;
    private final Counter bookingsConfirmedCounter;
    private final Counter paymentFailuresCounter;
    private final Timer expiryBatchDurationTimer;

    @Autowired
    public BookingMetricsService(
            MeterRegistry meterRegistry,
            @Autowired(required = false) OutboxEventRepository outboxEventRepository
    ) {
        this.meterRegistry = meterRegistry;

        this.reservationAttemptsCounter = Counter.builder(METRIC_RESERVATION_ATTEMPTS)
                .description("Total number of seat reservation attempts received")
                .register(meterRegistry);

        this.reservationConflictsCounter = Counter.builder(METRIC_RESERVATION_CONFLICTS)
                .description("Total number of reservation conflicts due to unavailable/held seats or lock contention")
                .register(meterRegistry);

        this.reservationsExpiredCounter = Counter.builder(METRIC_RESERVATIONS_EXPIRED)
                .description("Total number of held reservations reclaimed by the expiry worker")
                .register(meterRegistry);

        this.bookingsConfirmedCounter = Counter.builder(METRIC_BOOKINGS_CONFIRMED)
                .description("Total number of bookings atomically confirmed after payment settlement")
                .register(meterRegistry);

        this.paymentFailuresCounter = Counter.builder(METRIC_PAYMENT_FAILURES)
                .description("Total number of failed payment attempts across gateway sync, callbacks, and reconciliation")
                .register(meterRegistry);

        this.expiryBatchDurationTimer = Timer.builder(METRIC_EXPIRY_BATCH_DURATION)
                .description("Execution duration of each reservation expiry worker batch sweep")
                .publishPercentileHistogram()
                .sla(Duration.ofMillis(100), Duration.ofMillis(500), Duration.ofSeconds(2))
                .register(meterRegistry);

        if (outboxEventRepository != null) {
            Gauge.builder(METRIC_OUTBOX_PENDING_COUNT, outboxEventRepository, BookingMetricsService::safePendingOutboxCount)
                    .description("Current count of unpublished rows waiting in outbox_events (published_at IS NULL)")
                    .register(meterRegistry);
        }
    }

    public BookingMetricsService(MeterRegistry meterRegistry) {
        this(meterRegistry, null);
    }

    public void recordReservationAttempt() {
        reservationAttemptsCounter.increment();
    }

    public void recordReservationConflict() {
        reservationConflictsCounter.increment();
    }

    public void recordReservationsExpired(int count) {
        if (count > 0) {
            reservationsExpiredCounter.increment(count);
        }
    }

    public void recordBookingConfirmed() {
        bookingsConfirmedCounter.increment();
    }

    public void recordPaymentFailure() {
        paymentFailuresCounter.increment();
    }

    public Timer.Sample startTimer() {
        return Timer.start(meterRegistry);
    }

    public void recordExpiryBatchDuration(Timer.Sample sample) {
        if (sample != null) {
            sample.stop(expiryBatchDurationTimer);
        }
    }

    public void recordExpiryBatchDuration(long durationNanos) {
        if (durationNanos >= 0) {
            expiryBatchDurationTimer.record(durationNanos, TimeUnit.NANOSECONDS);
        }
    }

    private static double safePendingOutboxCount(OutboxEventRepository repository) {
        try {
            return repository.countByPublishedAtIsNull();
        } catch (Exception ex) {
            log.debug("Unable to query outbox_pending_count gauge: {}", ex.getMessage());
            return 0.0;
        }
    }
}
