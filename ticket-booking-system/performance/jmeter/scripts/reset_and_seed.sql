-- ============================================================================
-- Task 31: Idempotent Oracle 23c Free Reset & Seed Script for JMeter Load Tests
-- Resets transactional state + seeds 500 customers, 1 movie, 1 theatre,
-- 1 screen (1,000 seats), and 5 scheduled shows (5,000 AVAILABLE show_seats).
-- ============================================================================

SET SERVEROUTPUT ON;
WHENEVER SQLERROR EXIT SQL.SQLCODE;

-- 1. Clean transactional and test inventory tables in FK-safe order (tolerating unmigrated optional tables)
DECLARE
    TYPE t_tables IS VARRAY(16) OF VARCHAR2(64);
    v_tables t_tables := t_tables(
        'OUTBOX_EVENTS',
        'PROCESSED_EVENTS',
        'BOOKING_EVENTS',
        'PAYMENT_EVENTS',
        'PAYMENT_REFUNDS',
        'PAYMENTS',
        'BOOKINGS',
        'RESERVATION_SEATS',
        'SHOW_SEATS',
        'RESERVATIONS',
        'REFRESH_TOKENS',
        'SHOWS',
        'SEATS',
        'SCREENS',
        'THEATRES',
        'MOVIES'
    );
BEGIN
    FOR i IN 1 .. v_tables.COUNT LOOP
        BEGIN
            EXECUTE IMMEDIATE 'DELETE FROM ' || v_tables(i);
        EXCEPTION
            WHEN OTHERS THEN
                IF SQLCODE != -942 THEN
                    RAISE;
                END IF;
        END;
    END LOOP;

    DELETE FROM users WHERE email LIKE 'loaduser%@perf.local' OR email = 'perfadmin@perf.local';
END;
/
COMMIT;

-- 2. Seed 500 pre-created load-test customers + 1 perf admin
INSERT INTO users (email, password_hash, full_name, phone, role, enabled)
SELECT
    'loaduser' || LEVEL || '@perf.local',
    '$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5L2j7V8m0d3z1d8iB8s0r3eG8Q4yK',
    'Load User ' || LEVEL,
    '+9198000' || LPAD(LEVEL, 5, '0'),
    'CUSTOMER',
    1
FROM dual
CONNECT BY LEVEL <= 500;

INSERT INTO users (email, password_hash, full_name, phone, role, enabled)
VALUES ('perfadmin@perf.local', '$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5L2j7V8m0d3z1d8iB8s0r3eG8Q4yK', 'Perf Admin', '+919800000000', 'ADMIN', 1);

-- 3. Seed Movie, Theatre, Screen, and 1,000 Physical Seats (50 rows x 20 seats)
INSERT INTO movies (title, description, duration_minutes, language, genre, rating, release_date, is_active)
VALUES ('Perf Test Blockbuster', 'Load testing benchmark movie', 150, 'English', 'Sci-Fi', 'PG-13', DATE '2026-01-01', 1);

INSERT INTO theatres (name, address, city, state, pincode, is_active)
VALUES ('Perf IMAX Multiplex', '100 MG Road', 'Bengaluru', 'KA', '560001', 1);

INSERT INTO screens (theatre_id, name, total_seats, screen_type, is_active)
SELECT id, 'Perf Screen 1', 1000, 'IMAX', 1
FROM theatres
WHERE name = 'Perf IMAX Multiplex'
  AND ROWNUM = 1;

INSERT INTO seats (screen_id, seat_row, seat_number, seat_type)
WITH screen_ref AS (
    SELECT id AS screen_id FROM screens WHERE name = 'Perf Screen 1' AND ROWNUM = 1
),
rows_gen AS (
    SELECT LEVEL AS r_idx, 'R' || LPAD(LEVEL, 2, '0') AS seat_row FROM dual CONNECT BY LEVEL <= 50
),
cols_gen AS (
    SELECT LEVEL AS c_idx FROM dual CONNECT BY LEVEL <= 20
)
SELECT
    s.screen_id,
    r.seat_row,
    r.seat_row || '-' || LPAD(c.c_idx, 2, '0'),
    CASE
        WHEN r.r_idx <= 10 THEN 'VIP'
        WHEN r.r_idx <= 25 THEN 'PREMIUM'
        ELSE 'REGULAR'
    END
FROM screen_ref s
CROSS JOIN rows_gen r
CROSS JOIN cols_gen c;

-- 4. Seed 5 future scheduled shows and 5,000 AVAILABLE show_seats (1,000 per show)
INSERT INTO shows (movie_id, screen_id, show_time, end_time, base_price, available_seats, status, version)
WITH m AS (SELECT id AS movie_id FROM movies WHERE title = 'Perf Test Blockbuster' AND ROWNUM = 1),
     sc AS (SELECT id AS screen_id FROM screens WHERE name = 'Perf Screen 1' AND ROWNUM = 1),
     slots AS (SELECT LEVEL AS slot_num FROM dual CONNECT BY LEVEL <= 5)
SELECT
    m.movie_id,
    sc.screen_id,
    SYS_EXTRACT_UTC(SYSTIMESTAMP) + NUMTODSINTERVAL(slots.slot_num * 4, 'HOUR'),
    SYS_EXTRACT_UTC(SYSTIMESTAMP) + NUMTODSINTERVAL(slots.slot_num * 4 + 3, 'HOUR'),
    300.00,
    1000,
    'SCHEDULED',
    0
FROM m
CROSS JOIN sc
CROSS JOIN slots;

INSERT INTO show_seats (show_id, seat_id, price, status, version)
SELECT
    sh.id,
    st.id,
    CASE st.seat_type
        WHEN 'VIP' THEN 500.00
        WHEN 'PREMIUM' THEN 400.00
        ELSE 300.00
    END,
    'AVAILABLE',
    0
FROM shows sh
JOIN seats st ON st.screen_id = sh.screen_id;

COMMIT;
EXIT;
