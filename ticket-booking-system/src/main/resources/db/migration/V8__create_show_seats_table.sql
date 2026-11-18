-- ============================================================================
-- V8__create_show_seats_table.sql
-- ============================================================================

CREATE TABLE show_seats (
    id             NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                  CONSTRAINT pk_show_seats PRIMARY KEY,
    show_id        NUMBER(19)     NOT NULL,
    seat_id        NUMBER(19)     NOT NULL,
    price          NUMBER(12, 2)  NOT NULL,
    status         VARCHAR2(20)   DEFAULT 'AVAILABLE' NOT NULL,
    version        NUMBER(10)     DEFAULT 0 NOT NULL,
    created_at     TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at     TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_show_seats_show       FOREIGN KEY (show_id) REFERENCES shows(id),
    CONSTRAINT fk_show_seats_seat       FOREIGN KEY (seat_id) REFERENCES seats(id),
    CONSTRAINT uq_show_seats_show_seat  UNIQUE (show_id, seat_id),
    CONSTRAINT chk_show_seats_status    CHECK (status IN ('AVAILABLE', 'LOCKED', 'BOOKED')),
    CONSTRAINT chk_show_seats_price     CHECK (price >= 0)
);

-- INDEX: Fast lookup of all seat states for a show
CREATE INDEX idx_show_seats_show_id ON show_seats(show_id);

-- INDEX: Fast lookup by physical seat
CREATE INDEX idx_show_seats_seat_id ON show_seats(seat_id);

-- COMPOSITE INDEX: Filter available seats for a show
CREATE INDEX idx_show_seats_show_status ON show_seats(show_id, status);

COMMENT ON TABLE  show_seats         IS 'Show-specific seat inventory and concurrency state anchor';
COMMENT ON COLUMN show_seats.price   IS 'Seat price for this show in NUMBER(12,2)';
COMMENT ON COLUMN show_seats.status  IS 'AVAILABLE | LOCKED | BOOKED';
COMMENT ON COLUMN show_seats.version IS 'Optimistic lock version for atomic state checks';
