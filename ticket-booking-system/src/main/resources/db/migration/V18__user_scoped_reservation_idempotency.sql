-- ============================================================================
-- V18__user_scoped_reservation_idempotency.sql
-- ============================================================================

-- Drop global idempotency key unique constraint if present
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE reservations DROP CONSTRAINT uq_reservations_idempotency DROP INDEX';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2443 AND SQLCODE != -2261 THEN
            RAISE;
        END IF;
END;
/

-- Add user-scoped composite unique constraint (which automatically creates the unique index in Oracle)
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE reservations ADD CONSTRAINT uq_reservations_user_idempotency UNIQUE (user_id, idempotency_key)';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2261 THEN RAISE; END IF;
END;
/
