-- ============================================================================
-- V7__create_shows_table.sql
-- ============================================================================

CREATE TABLE shows (
    id                 NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                      CONSTRAINT pk_shows PRIMARY KEY,
    movie_id           NUMBER(19)     NOT NULL,
    screen_id          NUMBER(19)     NOT NULL,
    show_time          TIMESTAMP(6)   NOT NULL,
    end_time           TIMESTAMP(6)   NOT NULL,
    base_price         NUMBER(12, 2)  NOT NULL,
    available_seats    NUMBER(5)      DEFAULT 0 NOT NULL,
    status             VARCHAR2(20)   DEFAULT 'SCHEDULED' NOT NULL,
    version            NUMBER(10)     DEFAULT 0 NOT NULL,
    created_at         TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at         TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT fk_shows_movie            FOREIGN KEY (movie_id)  REFERENCES movies(id),
    CONSTRAINT fk_shows_screen           FOREIGN KEY (screen_id) REFERENCES screens(id),
    CONSTRAINT chk_shows_status          CHECK (status IN ('SCHEDULED', 'CANCELLED', 'COMPLETED')),
    CONSTRAINT chk_shows_base_price      CHECK (base_price >= 0),
    CONSTRAINT chk_shows_avail_seats     CHECK (available_seats >= 0),
    CONSTRAINT chk_shows_end_after_start CHECK (end_time > show_time)
);

-- INDEX: Fast lookup of shows for a movie
CREATE INDEX idx_shows_movie_id ON shows(movie_id);

-- INDEX: Conflict detection and screen schedule queries
CREATE INDEX idx_shows_screen_id ON shows(screen_id);

-- INDEX: Date/time range queries (shows today, shows this weekend)
CREATE INDEX idx_shows_show_time ON shows(show_time);

-- COMPOSITE INDEX: Core customer discovery query (upcoming scheduled shows)
CREATE INDEX idx_shows_status_time ON shows(status, show_time);

COMMENT ON TABLE  shows                 IS 'Scheduled screening of a movie in a screen at a specific UTC time';
COMMENT ON COLUMN shows.base_price      IS 'Standard seat price in NUMBER(12,2)';
COMMENT ON COLUMN shows.available_seats IS 'Denormalized count of AVAILABLE show_seats';
COMMENT ON COLUMN shows.version         IS 'Optimistic lock version for admin updates and status transitions';
COMMENT ON COLUMN shows.show_time       IS 'Start time stored in UTC';
COMMENT ON COLUMN shows.end_time        IS 'End time stored in UTC';
