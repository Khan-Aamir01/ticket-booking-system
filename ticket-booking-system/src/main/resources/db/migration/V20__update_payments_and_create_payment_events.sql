-- ============================================================================
-- V20__update_payments_and_create_payment_events.sql
-- ============================================================================

-- 1. Extend payments table with attempt tracking, ownership, and callback metadata
ALTER TABLE payments ADD (
    user_id                NUMBER(19),
    attempt_number         NUMBER(10)     DEFAULT 1 NOT NULL,
    gateway_transaction_id VARCHAR2(100),
    failure_reason         VARCHAR2(500),
    callback_received_at   TIMESTAMP(6)
);

ALTER TABLE payments ADD CONSTRAINT fk_payments_user
    FOREIGN KEY (user_id) REFERENCES users(id);

CREATE INDEX idx_payments_user_id ON payments(user_id);
CREATE INDEX idx_payments_booking_attempt ON payments(booking_id, attempt_number);

-- 2. Update payment status check constraint to support INITIATED, PENDING, SUCCESS, FAILED, REFUNDED
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE payments DROP CONSTRAINT chk_payments_status';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2443 THEN RAISE; END IF;
END;
/

ALTER TABLE payments ADD CONSTRAINT chk_payments_status
    CHECK (status IN ('INITIATED', 'PENDING', 'SUCCESS', 'FAILED', 'REFUNDED'));

ALTER TABLE payments MODIFY (status DEFAULT 'INITIATED');

-- 3. Create payment_events table for immutable audit trail of payment state transitions
CREATE TABLE payment_events (
    id          NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                               CONSTRAINT pk_payment_events PRIMARY KEY,
    payment_id  NUMBER(19)     NOT NULL,
    event_type  VARCHAR2(50)   NOT NULL,
    from_status VARCHAR2(20),
    to_status   VARCHAR2(20)   NOT NULL,
    payload     CLOB           NOT NULL,
    created_at  TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    created_by  VARCHAR2(100)  DEFAULT 'SYSTEM' NOT NULL,
    CONSTRAINT fk_payment_events_payment FOREIGN KEY (payment_id) REFERENCES payments(id),
    CONSTRAINT chk_payment_events_type CHECK (event_type IN (
        'PAYMENT_INITIATED',
        'PAYMENT_PROCESSING',
        'PAYMENT_SUCCEEDED',
        'PAYMENT_FAILED',
        'PAYMENT_RESPONSE_LOST',
        'PAYMENT_CALLBACK_RECEIVED',
        'PAYMENT_DUPLICATE_CALLBACK',
        'PAYMENT_REFUNDED'
    ))
);

CREATE INDEX idx_payment_events_payment_id ON payment_events(payment_id);
CREATE INDEX idx_payment_events_type_time ON payment_events(event_type, created_at);

COMMENT ON TABLE  payment_events            IS 'Immutable append-only audit log for payment attempt state transitions';
COMMENT ON COLUMN payment_events.payload    IS 'JSON payload capturing gateway metadata and transition context';
