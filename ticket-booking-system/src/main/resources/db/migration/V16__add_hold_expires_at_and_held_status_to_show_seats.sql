-- ============================================================================
-- V16__add_hold_expires_at_and_held_status_to_show_seats.sql
-- ============================================================================

-- Add hold_expires_at to track temporary checkout holds directly on show_seats
ALTER TABLE show_seats ADD (hold_expires_at TIMESTAMP(6));

-- Drop existing check constraint and expand it to include 'HELD'
ALTER TABLE show_seats DROP CONSTRAINT chk_show_seats_status;
ALTER TABLE show_seats ADD CONSTRAINT chk_show_seats_status
    CHECK (status IN ('AVAILABLE', 'LOCKED', 'HELD', 'BOOKED'));

-- Index to quickly query active or expired holds for a show
CREATE INDEX idx_show_seats_held_expires ON show_seats(status, hold_expires_at);

COMMENT ON COLUMN show_seats.hold_expires_at IS 'UTC timestamp when temporary checkout reservation hold expires';
