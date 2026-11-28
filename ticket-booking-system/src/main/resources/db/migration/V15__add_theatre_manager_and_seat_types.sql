-- ============================================================================
-- V15__add_theatre_manager_and_seat_types.sql
-- ============================================================================

-- Add optional manager_id to theatres table to associate assigned THEATRE_MANAGER users
ALTER TABLE theatres ADD (
    manager_id NUMBER(19) CONSTRAINT fk_theatres_manager REFERENCES users(id)
);

CREATE INDEX idx_theatres_manager_id ON theatres(manager_id);

-- Relax seat_type check constraint to explicitly support REGULAR, PREMIUM, RECLINER alongside legacy values
ALTER TABLE seats DROP CONSTRAINT chk_seats_type;
ALTER TABLE seats ADD CONSTRAINT chk_seats_type CHECK (
    seat_type IN ('STANDARD', 'REGULAR', 'PREMIUM', 'VIP', 'RECLINER', 'WHEELCHAIR')
);

COMMENT ON COLUMN theatres.manager_id IS 'Assigned THEATRE_MANAGER user ID for RBAC authorization';
