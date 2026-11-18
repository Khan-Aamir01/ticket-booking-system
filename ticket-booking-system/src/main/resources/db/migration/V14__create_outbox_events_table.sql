-- ============================================================================
-- V14__create_outbox_events_table.sql
-- ============================================================================

CREATE TABLE outbox_events (
    id             NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                  CONSTRAINT pk_outbox_events PRIMARY KEY,
    aggregate_type VARCHAR2(50)   NOT NULL,
    aggregate_id   VARCHAR2(100)  NOT NULL,
    event_type     VARCHAR2(100)  NOT NULL,
    payload        CLOB           NOT NULL,
    status         VARCHAR2(20)   DEFAULT 'PENDING' NOT NULL,
    retry_count    NUMBER(3)      DEFAULT 0 NOT NULL,
    error_message  VARCHAR2(1000),
    created_at     TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    processed_at   TIMESTAMP(6),
    CONSTRAINT chk_outbox_status CHECK (status IN ('PENDING', 'PROCESSED', 'FAILED'))
);

-- COMPOSITE INDEX: Poller query filtering PENDING events ordered by arrival time
CREATE INDEX idx_outbox_status_created ON outbox_events(status, created_at);

-- INDEX: Fast audit lookup for all outbox events related to a specific aggregate
CREATE INDEX idx_outbox_aggregate ON outbox_events(aggregate_type, aggregate_id);

COMMENT ON TABLE  outbox_events                IS 'Transactional Outbox table for reliable asynchronous messaging';
COMMENT ON COLUMN outbox_events.aggregate_type IS 'Domain entity type e.g. BOOKING, RESERVATION, PAYMENT';
COMMENT ON COLUMN outbox_events.aggregate_id   IS 'Identity of the aggregate e.g. booking ID or reference';
COMMENT ON COLUMN outbox_events.status         IS 'PENDING | PROCESSED | FAILED';
COMMENT ON COLUMN outbox_events.retry_count    IS 'Number of failed dispatch attempts before marking FAILED';
