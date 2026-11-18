-- ============================================================================
-- V11__create_bookings_table.sql
-- ============================================================================

CREATE TABLE bookings (
    id                NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                     CONSTRAINT pk_bookings PRIMARY KEY,
    booking_reference VARCHAR2(64)   NOT NULL,
    idempotency_key   VARCHAR2(100)  NOT NULL,
    user_id           NUMBER(19)     NOT NULL,
    show_id           NUMBER(19)     NOT NULL,
    reservation_id    NUMBER(19)     NOT NULL,
    total_amount      NUMBER(12, 2)  NOT NULL,
    status            VARCHAR2(20)   DEFAULT 'CONFIRMED' NOT NULL,
    booking_time      TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    version           NUMBER(10)     DEFAULT 0 NOT NULL,
    created_at        TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at        TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_bookings_user            FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT fk_bookings_show            FOREIGN KEY (show_id) REFERENCES shows(id),
    CONSTRAINT fk_bookings_reservation     FOREIGN KEY (reservation_id) REFERENCES reservations(id),
    CONSTRAINT uq_bookings_reference       UNIQUE (booking_reference),
    CONSTRAINT uq_bookings_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT uq_bookings_reservation     UNIQUE (reservation_id),
    CONSTRAINT chk_bookings_status         CHECK (status IN ('CONFIRMED', 'CANCELLED', 'REFUNDED')),
    CONSTRAINT chk_bookings_amount         CHECK (total_amount >= 0)
);

-- INDEX: Customer booking history lookup
CREATE INDEX idx_bookings_user_id ON bookings(user_id);

-- INDEX: Show-level booking tracking
CREATE INDEX idx_bookings_show_id ON bookings(show_id);

-- Note: reservation_id is already uniquely indexed by the uq_bookings_reservation constraint

-- COMPOSITE INDEX: Operational reporting on recent confirmed/cancelled bookings
CREATE INDEX idx_bookings_status_time ON bookings(status, booking_time);

COMMENT ON TABLE  bookings                   IS 'Confirmed customer ticket orders created after successful payment';
COMMENT ON COLUMN bookings.booking_reference IS 'Human-readable ticket code e.g. BKG-8F21-2026';
COMMENT ON COLUMN bookings.idempotency_key   IS 'Client-supplied or gateway-derived unique idempotency token';
COMMENT ON COLUMN bookings.total_amount      IS 'Total paid amount in NUMBER(12,2)';
COMMENT ON COLUMN bookings.version           IS 'Optimistic lock version for safe cancellation/refund flows';
COMMENT ON COLUMN bookings.booking_time      IS 'Confirmation time in UTC';
