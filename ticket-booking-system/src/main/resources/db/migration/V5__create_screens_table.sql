-- ============================================================================
-- V5__create_screens_table.sql
-- ============================================================================

CREATE TABLE screens (
    id             NUMBER(19)    GENERATED ALWAYS AS IDENTITY
                                 CONSTRAINT pk_screens PRIMARY KEY,
    theatre_id     NUMBER(19)    NOT NULL,
    name           VARCHAR2(100) NOT NULL,
    total_seats    NUMBER(5)     NOT NULL,
    screen_type    VARCHAR2(20)  DEFAULT 'STANDARD' NOT NULL,
    is_active      NUMBER(1)     DEFAULT 1 NOT NULL,
    created_at     TIMESTAMP(6)  DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at     TIMESTAMP(6)  DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_screens_theatre   FOREIGN KEY (theatre_id) REFERENCES theatres(id),
    CONSTRAINT chk_screens_seats    CHECK (total_seats > 0),
    CONSTRAINT chk_screens_type     CHECK (screen_type IN ('STANDARD', 'IMAX', 'DOLBY', '4DX')),
    CONSTRAINT chk_screens_active   CHECK (is_active IN (0, 1))
);

-- INDEX: Prevent table lock escalation on parent delete and accelerate child lookup
CREATE INDEX idx_screens_theatre_id ON screens(theatre_id);

COMMENT ON TABLE  screens             IS 'Auditorium within a theatre; parent of physical seats and scheduled shows';
COMMENT ON COLUMN screens.total_seats IS 'Physical seat capacity count';
COMMENT ON COLUMN screens.screen_type IS 'STANDARD | IMAX | DOLBY | 4DX';
COMMENT ON COLUMN screens.created_at  IS 'Row creation time in UTC';
COMMENT ON COLUMN screens.updated_at  IS 'Row last update time in UTC';
