-- ============================================================================
-- V3__create_movies_table.sql
-- ============================================================================

CREATE TABLE movies (
    id                 NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                      CONSTRAINT pk_movies PRIMARY KEY,
    title              VARCHAR2(500)  NOT NULL,
    description        CLOB,
    duration_minutes   NUMBER(5)      NOT NULL,
    language           VARCHAR2(50)   NOT NULL,
    genre              VARCHAR2(100),
    rating             VARCHAR2(10),
    release_date       DATE,
    poster_url         VARCHAR2(1000),
    is_active          NUMBER(1)      DEFAULT 1 NOT NULL,
    created_at         TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at         TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT chk_movies_duration CHECK (duration_minutes > 0),
    CONSTRAINT chk_movies_active   CHECK (is_active IN (0, 1))
);

COMMENT ON TABLE  movies                  IS 'Movie catalogue; referenced by scheduled shows';
COMMENT ON COLUMN movies.duration_minutes IS 'Runtime in minutes; used to calculate show end_time';
COMMENT ON COLUMN movies.rating           IS 'Certification rating e.g. U, UA, A, R';
COMMENT ON COLUMN movies.is_active        IS '1 = active in catalogue, 0 = soft-deleted';
COMMENT ON COLUMN movies.created_at       IS 'Row creation time in UTC';
COMMENT ON COLUMN movies.updated_at       IS 'Row last update time in UTC';
