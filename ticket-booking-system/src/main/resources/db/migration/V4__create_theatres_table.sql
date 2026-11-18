-- ============================================================================
-- V4__create_theatres_table.sql
-- ============================================================================

CREATE TABLE theatres (
    id           NUMBER(19)    GENERATED ALWAYS AS IDENTITY
                               CONSTRAINT pk_theatres PRIMARY KEY,
    name         VARCHAR2(255) NOT NULL,
    address      VARCHAR2(500) NOT NULL,
    city         VARCHAR2(100) NOT NULL,
    state        VARCHAR2(100),
    pincode      VARCHAR2(10),
    phone        VARCHAR2(20),
    is_active    NUMBER(1)     DEFAULT 1 NOT NULL,
    created_at   TIMESTAMP(6)  DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at   TIMESTAMP(6)  DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT chk_theatres_active CHECK (is_active IN (0, 1))
);

COMMENT ON TABLE  theatres           IS 'Physical cinema venue; parent entity of screens';
COMMENT ON COLUMN theatres.is_active IS '1 = active venue, 0 = closed/soft-deleted';
COMMENT ON COLUMN theatres.created_at IS 'Row creation time in UTC';
COMMENT ON COLUMN theatres.updated_at IS 'Row last update time in UTC';
