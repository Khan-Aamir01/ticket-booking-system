package com.ticketbooking.messaging.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * Claims a bounded batch of unpublished PENDING outbox rows using Oracle
     * {@code FOR UPDATE SKIP LOCKED}. Concurrent publisher workers skip locked rows
     * and claim disjoint batches without double-sending or lock contention.
     */
    @Query(
            value = """
                SELECT * FROM outbox_events
                WHERE published_at IS NULL
                  AND status = 'PENDING'
                  AND ROWNUM <= :batchSize
                FOR UPDATE SKIP LOCKED
            """,
            nativeQuery = true
    )
    List<OutboxEvent> claimUnpublishedBatchSkipLocked(@Param("batchSize") int batchSize);

    List<OutboxEvent> findByAggregateIdOrderByCreatedAtAsc(String aggregateId);

    List<OutboxEvent> findByAggregateIdAndEventTypeOrderByCreatedAtAsc(String aggregateId, String eventType);

    long countByPublishedAtIsNull();
}
