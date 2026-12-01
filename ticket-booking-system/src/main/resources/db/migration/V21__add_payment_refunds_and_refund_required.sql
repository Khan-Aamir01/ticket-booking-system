-- ============================================================================
-- V21__add_payment_refunds_and_refund_required.sql
-- ============================================================================

-- 1. Expand payments.status check constraint to support REFUND_REQUIRED
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE payments DROP CONSTRAINT chk_payments_status';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2443 THEN RAISE; END IF;
END;
/

ALTER TABLE payments ADD CONSTRAINT chk_payments_status
    CHECK (status IN ('INITIATED', 'PENDING', 'SUCCESS', 'FAILED', 'REFUND_REQUIRED', 'REFUNDED'));

-- 2. Expand payment_events.event_type check constraint for compensation and reconciliation events
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE payment_events DROP CONSTRAINT chk_payment_events_type';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2443 THEN RAISE; END IF;
END;
/

ALTER TABLE payment_events ADD CONSTRAINT chk_payment_events_type CHECK (event_type IN (
    'PAYMENT_INITIATED',
    'PAYMENT_PROCESSING',
    'PAYMENT_SUCCEEDED',
    'PAYMENT_FAILED',
    'PAYMENT_RESPONSE_LOST',
    'PAYMENT_CALLBACK_RECEIVED',
    'PAYMENT_DUPLICATE_CALLBACK',
    'PAYMENT_REFUND_REQUIRED',
    'PAYMENT_REFUNDED',
    'PAYMENT_RECONCILED'
));

-- 3. Create payment_refunds compensation ledger table
CREATE TABLE payment_refunds (
    id                NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                     CONSTRAINT pk_payment_refunds PRIMARY KEY,
    refund_reference  VARCHAR2(100)  NOT NULL,
    payment_id        NUMBER(19)     NOT NULL,
    booking_id        NUMBER(19),
    gateway_refund_id VARCHAR2(100),
    amount            NUMBER(12, 2)  NOT NULL,
    currency          VARCHAR2(3)    DEFAULT 'INR' NOT NULL,
    reason            VARCHAR2(500)  NOT NULL,
    status            VARCHAR2(20)   DEFAULT 'PENDING' NOT NULL,
    gateway_provider  VARCHAR2(50)   NOT NULL,
    gateway_response  CLOB,
    created_at        TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at        TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_payment_refunds_payment FOREIGN KEY (payment_id) REFERENCES payments(id),
    CONSTRAINT fk_payment_refunds_booking FOREIGN KEY (booking_id) REFERENCES bookings(id),
    CONSTRAINT uq_payment_refunds_ref     UNIQUE (refund_reference),
    CONSTRAINT chk_payment_refunds_status CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    CONSTRAINT chk_payment_refunds_amount CHECK (amount >= 0)
);

CREATE INDEX idx_payment_refunds_payment_id ON payment_refunds(payment_id);
CREATE INDEX idx_payment_refunds_booking_id ON payment_refunds(booking_id);
CREATE INDEX idx_payment_refunds_status     ON payment_refunds(status);

COMMENT ON TABLE payment_refunds IS 'Compensation and cancellation refund ledger linked to payment attempts';
