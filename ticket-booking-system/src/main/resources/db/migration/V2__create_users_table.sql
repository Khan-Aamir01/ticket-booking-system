-- ============================================================================
-- V2__create_users_table.sql
-- ============================================================================

CREATE TABLE users (
    id               NUMBER(19)     GENERATED ALWAYS AS IDENTITY
                                    CONSTRAINT pk_users PRIMARY KEY,
    email            VARCHAR2(255)  NOT NULL,
    password_hash    VARCHAR2(255)  NOT NULL,
    full_name        VARCHAR2(255)  NOT NULL,
    phone            VARCHAR2(20),
    role             VARCHAR2(20)   DEFAULT 'CUSTOMER' NOT NULL,
    enabled          NUMBER(1)      DEFAULT 1 NOT NULL,
    created_at       TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    updated_at       TIMESTAMP(6)   DEFAULT SYS_EXTRACT_UTC(SYSTIMESTAMP) NOT NULL,
    CONSTRAINT uq_users_email    UNIQUE (email),
    CONSTRAINT chk_users_role    CHECK  (role IN ('CUSTOMER', 'ADMIN', 'THEATRE_MANAGER')),
    CONSTRAINT chk_users_enabled CHECK  (enabled IN (0, 1))
);

COMMENT ON TABLE  users               IS 'Application users: customers, admins, theatre managers';
COMMENT ON COLUMN users.id            IS 'Surrogate primary key (Oracle identity column)';
COMMENT ON COLUMN users.email         IS 'Login credential and business-unique user identity';
COMMENT ON COLUMN users.password_hash IS 'BCrypt hash of user password';
COMMENT ON COLUMN users.role          IS 'Role for RBAC: CUSTOMER | ADMIN | THEATRE_MANAGER';
COMMENT ON COLUMN users.enabled       IS '1 = active, 0 = suspended';
COMMENT ON COLUMN users.created_at    IS 'Row creation time in UTC';
COMMENT ON COLUMN users.updated_at    IS 'Row last update time in UTC';
