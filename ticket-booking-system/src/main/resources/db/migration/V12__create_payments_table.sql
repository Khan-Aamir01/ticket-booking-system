-- ============================================================================
-- V12__create_payments_table.sql
-- ============================================================================

CREATE TABLE payments (
    id                    NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                         CONSTRAINT pk_payments PRIMARY KEY,
    reservation_id        NUMBER(19)     NOT NULL,
    booking_id            NUMBER(19),
    transaction_reference VARCHAR2(100)  NOT NULL,
    idempotency_key       VARCHAR2(100)  NOT NULL,
    amount                NUMBER(12, 2)  NOT NULL,
    currency              VARCHAR2(3)    DEFAULT 'INR' NOT NULL,
    payment_method        VARCHAR2(30)   NOT NULL,
    status                VARCHAR2(20)   DEFAULT 'PENDING' NOT NULL,
    gateway_provider      VARCHAR2(50)   NOT NULL,
    gateway_response      CLOB,
    version               NUMBER(10)     DEFAULT 0 NOT NULL,
    created_at            TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at            TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_payments_reservation    FOREIGN KEY (reservation_id) REFERENCES reservations(id),
    CONSTRAINT fk_payments_booking        FOREIGN KEY (booking_id) REFERENCES bookings(id),
    CONSTRAINT uq_payments_txn_ref        UNIQUE (transaction_reference),
    CONSTRAINT uq_payments_idempotency    UNIQUE (idempotency_key),
    CONSTRAINT chk_payments_status        CHECK (status IN ('PENDING', 'SUCCESS', 'FAILED', 'REFUNDED')),
    CONSTRAINT chk_payments_amount        CHECK (amount >= 0),
    CONSTRAINT chk_payments_method        CHECK (payment_method IN ('CARD', 'UPI', 'NET_BANKING', 'WALLET'))
);

-- INDEX: Retrieve payment records associated with a reservation
CREATE INDEX idx_payments_reservation_id ON payments(reservation_id);

-- INDEX: Retrieve payment record for a completed booking
CREATE INDEX idx_payments_booking_id ON payments(booking_id);

-- INDEX: Query by payment status
CREATE INDEX idx_payments_status ON payments(status);

COMMENT ON TABLE  payments                       IS 'Financial ledger capturing gateway transactions and audit payloads';
COMMENT ON COLUMN payments.transaction_reference IS 'Unique external gateway transaction reference ID';
COMMENT ON COLUMN payments.amount                IS 'Monetary amount processed in NUMBER(12,2)';
COMMENT ON COLUMN payments.status                IS 'PENDING | SUCCESS | FAILED | REFUNDED';
COMMENT ON COLUMN payments.version               IS 'Optimistic lock version for concurrency-safe webhook updates';
