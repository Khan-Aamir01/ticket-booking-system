-- ============================================================================
-- V22__add_published_at_to_outbox_events.sql
-- ============================================================================

-- Track authoritative Kafka broker acknowledgement timestamp (NULL until published & ACKed)
ALTER TABLE outbox_events ADD (
    published_at TIMESTAMP(6),
    topic        VARCHAR2(100)
);

-- Composite index for background poller scanning unpublished PENDING outbox rows in FIFO order
CREATE INDEX idx_outbox_unpublished ON outbox_events(published_at, status, created_at);

COMMENT ON COLUMN outbox_events.published_at IS 'UTC timestamp when message was acknowledged by Kafka broker; NULL while unpublished';
COMMENT ON COLUMN outbox_events.topic        IS 'Target Kafka topic for this outbox event';
