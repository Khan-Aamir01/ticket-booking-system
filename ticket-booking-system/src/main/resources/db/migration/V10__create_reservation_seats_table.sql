-- ============================================================================
-- V10__create_reservation_seats_table.sql
-- ============================================================================

CREATE TABLE reservation_seats (
    id                NUMBER(19)    GENERATED ALWAYS AS IDENTITY
                                    CONSTRAINT pk_reservation_seats PRIMARY KEY,
    reservation_id    NUMBER(19)    NOT NULL,
    show_seat_id      NUMBER(19)    NOT NULL,
    price             NUMBER(12, 2) NOT NULL,
    created_at        TIMESTAMP(6)  DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_res_seats_reservation FOREIGN KEY (reservation_id) REFERENCES reservations(id),
    CONSTRAINT fk_res_seats_show_seat   FOREIGN KEY (show_seat_id) REFERENCES show_seats(id),
    CONSTRAINT uq_res_seats_res_seat    UNIQUE (reservation_id, show_seat_id),
    CONSTRAINT chk_res_seats_price      CHECK (price >= 0)
);

-- INDEX: Retrieve all seats locked by a reservation
CREATE INDEX idx_res_seats_reservation_id ON reservation_seats(reservation_id);

-- INDEX: Reverse lookup of which reservation holds a specific show_seat
CREATE INDEX idx_res_seats_show_seat_id ON reservation_seats(show_seat_id);

COMMENT ON TABLE  reservation_seats           IS 'Join table mapping reservations to locked show_seats';
COMMENT ON COLUMN reservation_seats.price     IS 'Price snapshot in NUMBER(12,2) at time of reservation';
COMMENT ON COLUMN reservation_seats.created_at IS 'Row creation time in UTC';
