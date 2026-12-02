package com.ticketbooking.messaging.outbox;

import com.ticketbooking.messaging.event.DomainEvent;
import com.ticketbooking.messaging.producer.KafkaDomainEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Background publisher polling unpublished {@code outbox_events} in bounded batches
 * using Oracle {@code FOR UPDATE SKIP LOCKED}, synchronously waiting for Kafka broker
 * acknowledgement, and recording {@code published_at} only after ACK succeeds.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxPublisherService {

    private final OutboxEventRepository outboxEventRepository;
    private final OutboxService outboxService;
    private final KafkaDomainEventPublisher kafkaDomainEventPublisher;
    private final OutboxProperties outboxProperties;
    private final PlatformTransactionManager transactionManager;

    @Scheduled(fixedDelayString = "${outbox.publisher.fixed-delay-ms:2000}")
    public void scheduledPublishOutbox() {
        if (!outboxProperties.isEnabled()) {
            log.trace("Outbox publisher is disabled by configuration");
            return;
        }
        try {
            int published = publishPendingBatch();
            if (published > 0) {
                log.info("Outbox sweep published and acknowledged {} event(s) to Kafka", published);
            }
        } catch (Exception ex) {
            log.error("Unexpected error in scheduled outbox publisher sweep: {}", ex.getMessage(), ex);
        }
    }

    /**
     * Claims up to {@code batchSize} unpublished PENDING outbox rows under {@code FOR UPDATE SKIP LOCKED},
     * publishes each to Kafka waiting for broker ACK, and sets {@code published_at}.
     *
     * @return number of events successfully acknowledged by Kafka and marked published
     */
    public int publishPendingBatch() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        Integer count = tx.execute(status -> {
            List<OutboxEvent> batch = outboxEventRepository.claimUnpublishedBatchSkipLocked(
                    outboxProperties.getBatchSize());

            if (batch == null || batch.isEmpty()) {
                return 0;
            }

            log.debug("Claimed {} unpublished outbox row(s) via SKIP LOCKED", batch.size());

            int ackedCount = 0;
            long timeoutSeconds = Math.max(1L, outboxProperties.getSendTimeoutSeconds());

            for (OutboxEvent row : batch) {
                try {
                    DomainEvent event = outboxService.deserializeEvent(row.getEventType(), row.getPayload());

                    // Publish with aggregateId key and WAIT for Kafka broker acknowledgement before marking published_at
                    kafkaDomainEventPublisher.publish(event).get(timeoutSeconds, TimeUnit.SECONDS);

                    Instant now = Instant.now();
                    row.setPublishedAt(now);
                    row.setProcessedAt(now);
                    row.setStatus(OutboxStatus.PROCESSED);
                    row.setErrorMessage(null);
                    ackedCount++;
                } catch (Exception ex) {
                    int retries = (row.getRetryCount() != null ? row.getRetryCount() : 0) + 1;
                    row.setRetryCount(retries);
                    String errMsg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                    row.setErrorMessage(errMsg.length() > 1000 ? errMsg.substring(0, 1000) : errMsg);

                    if (retries >= outboxProperties.getMaxRetries()) {
                        row.setStatus(OutboxStatus.FAILED);
                        row.setProcessedAt(Instant.now());
                        log.error("Outbox event {} (type={}, aggregateId={}) exceeded max retries ({}); marking FAILED: {}",
                                row.getId(), row.getEventType(), row.getAggregateId(),
                                outboxProperties.getMaxRetries(), errMsg);
                    } else {
                        log.warn("Outbox event {} publish failed (attempt {}/{}); leaving published_at=NULL for retry: {}",
                                row.getId(), retries, outboxProperties.getMaxRetries(), errMsg);
                    }
                }
            }

            outboxEventRepository.saveAllAndFlush(batch);
            return ackedCount;
        });

        return count != null ? count : 0;
    }
}
