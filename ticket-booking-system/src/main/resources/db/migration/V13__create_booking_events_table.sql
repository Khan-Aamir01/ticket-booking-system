-- ============================================================================
-- V13__create_booking_events_table.sql
-- ============================================================================

CREATE TABLE booking_events (
    id             NUMBER(19)    GENERATED ALWAYS AS IDENTITY
                                 CONSTRAINT pk_booking_events PRIMARY KEY,
    booking_id     NUMBER(19)    NOT NULL,
    event_type     VARCHAR2(50)  NOT NULL,
    payload        CLOB          NOT NULL,
    created_at     TIMESTAMP(6)  DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    created_by     VARCHAR2(100) DEFAULT 'SYSTEM' NOT NULL,
    CONSTRAINT fk_booking_events_booking FOREIGN KEY (booking_id) REFERENCES bookings(id),
    CONSTRAINT chk_booking_events_type   CHECK (event_type IN (
        'BOOKING_CREATED',
        'SEATS_CONFIRMED',
        'PAYMENT_ATTACHED',
        'TICKET_GENERATED',
        'BOOKING_CANCELLED',
        'BOOKING_REFUNDED'
    ))
);

-- INDEX: Retrieve complete lifecycle event log for a booking
CREATE INDEX idx_booking_events_booking_id ON booking_events(booking_id);

-- COMPOSITE INDEX: Query events by type and timeline
CREATE INDEX idx_booking_events_type_time ON booking_events(event_type, created_at);

COMMENT ON TABLE  booking_events            IS 'Immutable append-only domain event log for booking state transitions';
COMMENT ON COLUMN booking_events.payload    IS 'JSON-serialized state payload at the moment event occurred';
COMMENT ON COLUMN booking_events.created_at IS 'Event occurrence timestamp in UTC';
