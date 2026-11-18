-- =============================================================================
-- Oracle Init Script: Creates the application user for ticket-booking-system
-- This runs automatically on FIRST container initialization (empty volume only).
-- On subsequent startups with existing data, Oracle skips this directory.
-- For existing databases, run manually:
--   docker exec ticket_booking_oracle bash -c "sqlplus sys/TicketSecret123@localhost:1521/FREEPDB1 as sysdba @/container-entrypoint-initdb.d/01_create_app_user.sql"
-- =============================================================================

ALTER SESSION SET CONTAINER = FREEPDB1;

CREATE USER ticket_user IDENTIFIED BY ticket_pass;
GRANT CONNECT, RESOURCE TO ticket_user;
GRANT CREATE SESSION TO ticket_user;
GRANT UNLIMITED TABLESPACE TO ticket_user;

EXIT;

