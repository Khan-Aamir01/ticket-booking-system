-- ============================================================================
-- V9__create_reservations_table.sql
-- ============================================================================

CREATE TABLE reservations (
    id                NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                     CONSTRAINT pk_reservations PRIMARY KEY,
    reservation_token VARCHAR2(64)   NOT NULL,
    user_id           NUMBER(19)     NOT NULL,
    show_id           NUMBER(19)     NOT NULL,
    status            VARCHAR2(20)   DEFAULT 'PENDING' NOT NULL,
    total_amount      NUMBER(12, 2)  NOT NULL,
    expires_at        TIMESTAMP(6)   NOT NULL,
    version           NUMBER(10)     DEFAULT 0 NOT NULL,
    created_at        TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at        TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_reservations_user    FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT fk_reservations_show    FOREIGN KEY (show_id) REFERENCES shows(id),
    CONSTRAINT uq_reservations_token   UNIQUE (reservation_token),
    CONSTRAINT chk_reservations_status CHECK (status IN ('PENDING', 'CONFIRMED', 'EXPIRED', 'CANCELLED')),
    CONSTRAINT chk_reservations_amount CHECK (total_amount >= 0)
);

-- INDEX: User booking history and active cart lookups
CREATE INDEX idx_reservations_user_id ON reservations(user_id);

-- INDEX: Show-level reservation queries
CREATE INDEX idx_reservations_show_id ON reservations(show_id);

-- COMPOSITE INDEX: Background cleaner task locating expired pending holds
CREATE INDEX idx_reservations_status_expires ON reservations(status, expires_at);

COMMENT ON TABLE  reservations                   IS 'Temporary checkout hold placed on show_seats with TTL';
COMMENT ON COLUMN reservations.reservation_token IS 'Secure unique token/UUID passed to checkout client';
COMMENT ON COLUMN reservations.total_amount      IS 'Total payable amount in NUMBER(12,2)';
COMMENT ON COLUMN reservations.expires_at        IS 'Reservation expiration deadline stored in UTC';
COMMENT ON COLUMN reservations.version           IS 'Optimistic lock version preventing race between confirm and expire';
