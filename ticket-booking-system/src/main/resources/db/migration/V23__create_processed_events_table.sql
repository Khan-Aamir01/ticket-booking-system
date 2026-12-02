-- ============================================================================
-- V23__create_processed_events_table.sql
-- ============================================================================

CREATE TABLE processed_events (
    id             NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                  CONSTRAINT pk_processed_events PRIMARY KEY,
    event_id       VARCHAR2(36)   NOT NULL,
    consumer_group VARCHAR2(100)  NOT NULL,
    event_type     VARCHAR2(100)  NOT NULL,
    aggregate_id   VARCHAR2(100)  NOT NULL,
    topic          VARCHAR2(100),
    partition_id   NUMBER(10),
    record_offset  NUMBER(19),
    processed_at   TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT uq_processed_events_event_id UNIQUE (event_id)
);

CREATE INDEX idx_processed_events_aggregate ON processed_events(aggregate_id, processed_at);

COMMENT ON TABLE  processed_events              IS 'Idempotency deduplication log for Kafka consumers';
COMMENT ON COLUMN processed_events.event_id     IS 'Globally unique UUID from DomainEvent; enforces exactly-once side-effect processing';
COMMENT ON COLUMN processed_events.processed_at IS 'UTC timestamp when event processing succeeded and committed';
