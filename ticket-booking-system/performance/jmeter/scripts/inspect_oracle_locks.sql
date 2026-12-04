-- ============================================================================
-- Task 32: Oracle Active Transactions (V$TRANSACTION), Row Lock Contention,
-- and Database CPU Diagnostic Queries
-- Run as SYS/SYSTEM or a privileged DBA user inside ticket_booking_oracle:
--   docker exec -i ticket_booking_oracle sqlplus -s system/TicketSecret123@localhost:1521/FREEPDB1 < inspect_oracle_locks.sql
-- ============================================================================

SET LINESIZE 220 PAGESIZE 100 TRIMSPOOL ON;

PROMPT === 1. ACTIVE TRANSACTIONS & DURATION (V$TRANSACTION + V$SESSION) ===
SELECT
    s.sid,
    s.serial#,
    s.username,
    s.status,
    t.start_time,
    ROUND((SYSDATE - t.start_date) * 86400, 3) AS tx_duration_sec,
    t.used_ublk AS undo_blocks,
    t.used_urec AS undo_records,
    s.event     AS wait_event,
    s.sql_id
FROM v$transaction t
JOIN v$session s ON t.ses_addr = s.taddr
ORDER BY tx_duration_sec DESC;

PROMPT === 2. ROW LOCKS & BLOCKING CHAINS (V$LOCK / ENQ: TX) ===
SELECT
    s.sid                  AS waiting_sid,
    s.blocking_session     AS blocker_sid,
    s.username,
    s.event,
    ROUND(s.wait_time_micro / 1000, 2) AS wait_ms,
    s.seconds_in_wait,
    o.object_name          AS locked_object,
    l.lmode,
    l.request
FROM v$session s
LEFT JOIN v$lock l ON l.sid = s.sid AND l.type IN ('TX', 'TM')
LEFT JOIN dba_objects o ON o.object_id = s.row_wait_obj#
WHERE s.blocking_session IS NOT NULL
   OR s.event LIKE 'enq: TX%'
ORDER BY s.wait_time_micro DESC;

PROMPT === 3. DATABASE CPU TIME MODEL (V$SYS_TIME_MODEL) ===
SELECT
    stat_name,
    ROUND(value / 1000000, 3) AS seconds
FROM v$sys_time_model
WHERE stat_name IN ('DB CPU', 'DB time', 'sql execute elapsed time')
ORDER BY seconds DESC;

PROMPT === 4. TOP ELAPSED & CONCURRENCY-BOUND SQL STATEMENTS (V$SQL) ===
SELECT
    sql_id,
    executions,
    ROUND(elapsed_time / 1000, 2) AS total_elapsed_ms,
    ROUND(cpu_time / 1000, 2)     AS total_cpu_ms,
    ROUND(application_wait_time / 1000, 2) AS app_lock_wait_ms,
    SUBSTR(sql_text, 1, 90)       AS sql_preview
FROM v$sql
WHERE parsing_schema_name = 'TICKET_USER'
  AND executions > 0
ORDER BY elapsed_time DESC
FETCH FIRST 15 ROWS ONLY;

EXIT;
