-- ============================================================================
-- V24__create_refresh_tokens_table.sql
-- ============================================================================

CREATE TABLE refresh_tokens (
    id          NUMBER(19)    GENERATED ALWAYS AS IDENTITY
                              CONSTRAINT pk_refresh_tokens PRIMARY KEY,
    user_id     NUMBER(19)    NOT NULL,
    token_hash  VARCHAR2(64)  NOT NULL,
    expires_at  TIMESTAMP(6)  NOT NULL,
    revoked_at  TIMESTAMP(6),
    created_at  TIMESTAMP(6)  DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX idx_refresh_tokens_user ON refresh_tokens(user_id, revoked_at);

COMMENT ON TABLE  refresh_tokens            IS 'Rotating SHA-256 hashed refresh tokens paired with short-lived access JWTs';
COMMENT ON COLUMN refresh_tokens.token_hash IS 'SHA-256 hex digest of opaque refresh token; plaintext token is never persisted';
