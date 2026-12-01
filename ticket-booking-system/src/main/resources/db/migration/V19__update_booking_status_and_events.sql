-- ============================================================================
-- V19__update_booking_status_and_events.sql
-- ============================================================================

-- 1. Update bookings status check constraint to support full lifecycle states:
-- PENDING_PAYMENT, CONFIRMED, FAILED, EXPIRED, CANCELLED (and REFUNDED)
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE bookings DROP CONSTRAINT chk_bookings_status';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2443 THEN RAISE; END IF; -- ORA-02443: constraint does not exist
END;
/

ALTER TABLE bookings ADD CONSTRAINT chk_bookings_status
    CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'FAILED', 'EXPIRED', 'CANCELLED', 'REFUNDED'));

ALTER TABLE bookings MODIFY (status DEFAULT 'PENDING_PAYMENT');

-- 2. Update booking_events event_type check constraint to support all lifecycle transitions
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE booking_events DROP CONSTRAINT chk_booking_events_type';
EXCEPTION
    WHEN OTHERS THEN
        IF SQLCODE != -2443 THEN RAISE; END IF; -- ORA-02443: constraint does not exist
END;
/

ALTER TABLE booking_events ADD CONSTRAINT chk_booking_events_type
    CHECK (event_type IN (
        'BOOKING_CREATED',
        'BOOKING_CONFIRMED',
        'BOOKING_FAILED',
        'BOOKING_EXPIRED',
        'BOOKING_CANCELLED',
        'SEATS_CONFIRMED',
        'PAYMENT_ATTACHED',
        'TICKET_GENERATED',
        'BOOKING_REFUNDED'
    ));
