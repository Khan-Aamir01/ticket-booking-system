-- ============================================================================
-- V6__create_seats_table.sql
-- ============================================================================

CREATE TABLE seats (
    id             NUMBER(19)   GENERATED ALWAYS AS IDENTITY
                                CONSTRAINT pk_seats PRIMARY KEY,
    screen_id      NUMBER(19)   NOT NULL,
    seat_number    VARCHAR2(10) NOT NULL,
    seat_row       VARCHAR2(5)  NOT NULL,
    seat_type      VARCHAR2(20) DEFAULT 'STANDARD' NOT NULL,
    created_at     TIMESTAMP(6) DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at     TIMESTAMP(6) DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_seats_screen        FOREIGN KEY (screen_id) REFERENCES screens(id),
    CONSTRAINT uq_seats_screen_number UNIQUE (screen_id, seat_number),
    CONSTRAINT chk_seats_type         CHECK  (seat_type IN ('STANDARD', 'PREMIUM', 'VIP', 'WHEELCHAIR'))
);

-- INDEX: Fast lookup of screen seat layout
CREATE INDEX idx_seats_screen_id ON seats(screen_id);

-- INDEX: Fast filtering by seat tier within a screen
CREATE INDEX idx_seats_screen_type ON seats(screen_id, seat_type);

COMMENT ON TABLE  seats             IS 'Physical seat blueprint per screen; availability tracked per-show in show_seats';
COMMENT ON COLUMN seats.seat_number IS 'Alphanumeric label shown to user e.g. A1, B12';
COMMENT ON COLUMN seats.seat_row    IS 'Row identifier e.g. A, B';
COMMENT ON COLUMN seats.seat_type   IS 'STANDARD | PREMIUM | VIP | WHEELCHAIR';
