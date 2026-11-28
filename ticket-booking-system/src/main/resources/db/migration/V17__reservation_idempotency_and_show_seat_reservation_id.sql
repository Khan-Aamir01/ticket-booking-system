-- ============================================================================
-- V17__reservation_idempotency_and_show_seat_reservation_id.sql
-- ============================================================================

-- 1. Add reservation_id to show_seats to directly anchor active holds/bookings
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE show_seats ADD (reservation_id NUMBER(19))';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -1430 THEN RAISE; END IF;
END;
/

BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE show_seats ADD CONSTRAINT fk_show_seats_reservation FOREIGN KEY (reservation_id) REFERENCES reservations(id)';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2275 AND SQLCODE != -2261 THEN RAISE; END IF;
END;
/

BEGIN
    EXECUTE IMMEDIATE 'CREATE INDEX idx_show_seats_reservation_id ON show_seats(reservation_id)';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -1408 AND SQLCODE != -955 THEN RAISE; END IF;
END;
/

-- 2. Add idempotency_key to reservations
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE reservations ADD (idempotency_key VARCHAR2(64))';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -1430 THEN RAISE; END IF;
END;
/

UPDATE reservations SET idempotency_key = reservation_token WHERE idempotency_key IS NULL;

BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE reservations MODIFY (idempotency_key VARCHAR2(64) NOT NULL)';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -1442 THEN RAISE; END IF;
END;
/

BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE reservations ADD CONSTRAINT uq_reservations_idempotency UNIQUE (idempotency_key)';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2261 THEN RAISE; END IF;
END;
/

-- 3. Expand check constraint on reservations status to support 'HELD'
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE reservations DROP CONSTRAINT chk_reservations_status';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2443 THEN RAISE; END IF;
END;
/

ALTER TABLE reservations ADD CONSTRAINT chk_reservations_status
    CHECK (status IN ('HELD', 'CONFIRMED', 'EXPIRED', 'CANCELLED', 'PENDING'));

COMMENT ON COLUMN show_seats.reservation_id IS 'Active reservation holding or booking this show seat';
COMMENT ON COLUMN reservations.idempotency_key IS 'Unique idempotency key from client ensuring exactly-once reservation placement';
