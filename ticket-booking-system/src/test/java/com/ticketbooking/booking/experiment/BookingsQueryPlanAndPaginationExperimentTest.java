package com.ticketbooking.booking.experiment;

import com.ticketbooking.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 29 Experiment:
 * Generates 5,000,000 skewed rows in Oracle 23c Free (bookings_bench) and compares:
 *  1. Selective user_id lookup BEFORE vs AFTER B-Tree index (EXPLAIN PLAN + DBMS_XPLAN.DISPLAY)
 *  2. Skewed hot user_id (30% selectivity) where index does NOT help (optimizer picks FULL TABLE SCAN)
 *  3. Deep-page pagination at offset 2,000,000: Unbounded vs OFFSET/FETCH vs Keyset (created_at, id)
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Task 29: 5M Skewed Bookings EXPLAIN PLAN, Selectivity & Deep Pagination Benchmark")
class BookingsQueryPlanAndPaginationExperimentTest extends AbstractIntegrationTest {

    private static final long TOTAL_ROWS = Long.getLong("task29.rows", 5_000_000L);
    private static final long CHUNK_SIZE = 1_000_000L;
    private static final long DEEP_OFFSET = Math.min(2_000_000L, Math.max(100L, TOTAL_ROWS / 2 - 100));
    private static final int PAGE_SIZE = 20;

    @Autowired
    private DataSource dataSource;

    private record QueryBenchmark(
            String label,
            String accessPath,
            long estimatedRows,
            long actualRows,
            String bufferGetsDisplay,
            double elapsedMs,
            String xplanText
    ) {}

    @BeforeAll
    void initBench() throws Exception {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            conn.setAutoCommit(false);
            dropBenchTableQuietly(st);

            st.execute("""
                CREATE TABLE bookings_bench (
                    id                NUMBER(19)     NOT NULL,
                    booking_reference VARCHAR2(32)   NOT NULL,
                    user_id           NUMBER(19)     NOT NULL,
                    show_id           NUMBER(19)     NOT NULL,
                    total_amount      NUMBER(12, 2)  NOT NULL,
                    status            VARCHAR2(20)   NOT NULL,
                    created_at        TIMESTAMP(6)   NOT NULL
                ) NOLOGGING
            """);

            long chunks = Math.max(1L, (TOTAL_ROWS + CHUNK_SIZE - 1) / CHUNK_SIZE);
            long inserted = 0L;
            long startNs = System.nanoTime();

            for (long c = 0; c < chunks; c++) {
                long remaining = TOTAL_ROWS - inserted;
                long batchRows = Math.min(CHUNK_SIZE, remaining);
                long offset = inserted;

                // Two 1000-row CTEs cross-joined produce up to 1,000,000 rows per direct-path INSERT with tiny PGA
                String insertSql = String.format("""
                    INSERT /*+ APPEND */ INTO bookings_bench (
                        id, booking_reference, user_id, show_id, total_amount, status, created_at
                    )
                    WITH g1 AS (SELECT /*+ MATERIALIZE */ LEVEL AS n FROM dual CONNECT BY LEVEL <= 1000),
                         g2 AS (SELECT /*+ MATERIALIZE */ LEVEL AS n FROM dual CONNECT BY LEVEL <= 1000),
                         seq_gen AS (
                             SELECT (%d + ROWNUM) AS seq
                             FROM g1 CROSS JOIN g2
                             WHERE ROWNUM <= %d
                         )
                    SELECT
                        seq,
                        'BKG-' || TO_CHAR(seq),
                        CASE
                            WHEN seq <= TRUNC(%d * 0.30) THEN 1
                            WHEN seq <= TRUNC(%d * 0.35) THEN 2
                            WHEN seq > (%d - 50) THEN 99999
                            ELSE 3 + MOD(seq, 998)
                        END,
                        1 + MOD(seq, 500),
                        250.00 + MOD(seq, 5) * 50,
                        CASE WHEN MOD(seq, 10) = 0 THEN 'CANCELLED' ELSE 'CONFIRMED' END,
                        TIMESTAMP '2026-01-01 00:00:00' + NUMTODSINTERVAL(TRUNC(seq / 10), 'SECOND')
                    FROM seq_gen
                """, offset, batchRows, TOTAL_ROWS, TOTAL_ROWS, TOTAL_ROWS);

                st.execute(insertSql);
                conn.commit();
                inserted += batchRows;
            }

            gatherStats(st);
            long seedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            System.out.printf("[TASK29-SEED] Inserted %,d skewed rows into BOOKINGS_BENCH in %d ms%n", inserted, seedMs);
        }
    }

    @AfterAll
    void cleanupBench() {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            dropBenchTableQuietly(st);
        } catch (Exception ignored) {
        }
    }

    @Test
    @DisplayName("Runs 5M-row EXPLAIN PLAN (before/after index + skew failure) and deep pagination comparison")
    void shouldAnalyzeIndexPlansSelectivityAndDeepPagination() throws Exception {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            conn.setAutoCommit(false);

            String selectiveSql =
                    "SELECT id, booking_reference, user_id, total_amount, status, created_at " +
                    "FROM bookings_bench WHERE user_id = 99999";
            String hotUserSql =
                    "SELECT id, booking_reference, user_id, total_amount, status, created_at " +
                    "FROM bookings_bench WHERE user_id = 1";
            String forcedHotIndexSql =
                    "SELECT /*+ INDEX(b idx_bench_user_id) */ id, booking_reference, user_id, total_amount, status, created_at " +
                    "FROM bookings_bench b WHERE user_id = 1";

            // 1. Selective lookup BEFORE index -> TABLE ACCESS FULL
            QueryBenchmark beforeIndex = measureQueryAndPlan(conn, st, "1. user_id=99999 (BEFORE idx)", selectiveSql, true);
            assertThat(beforeIndex.accessPath()).contains("TABLE ACCESS FULL");
            assertThat(beforeIndex.actualRows()).isEqualTo(50L);

            // Create B-Tree index on user_id and refresh histogram/index statistics
            st.execute("CREATE INDEX idx_bench_user_id ON bookings_bench(user_id) NOLOGGING");
            gatherStats(st);

            // 2. Selective lookup AFTER index -> INDEX RANGE SCAN
            QueryBenchmark afterIndex = measureQueryAndPlan(conn, st, "2. user_id=99999 (AFTER idx)", selectiveSql, true);
            assertThat(afterIndex.accessPath()).contains("INDEX RANGE SCAN");
            assertThat(afterIndex.actualRows()).isEqualTo(50L);
            // Hybrid histogram on 1,001 distinct users estimates ~886 rows out of 5M (0.018%) vs 50 actual
            assertThat(afterIndex.estimatedRows()).isBetween(1L, Math.max(5_000L, TOTAL_ROWS / 100L));

            // 3. Hot skewed user (30% of rows = 1.5M) WITH index -> optimizer chooses TABLE ACCESS FULL
            QueryBenchmark hotUserAutoPlan = measureQueryAndPlan(conn, st, "3. user_id=1 (30% skew, auto)", hotUserSql, false);
            assertThat(hotUserAutoPlan.accessPath()).contains("TABLE ACCESS FULL");
            assertThat(hotUserAutoPlan.actualRows()).isEqualTo((long) (TOTAL_ROWS * 0.30));

            // 3b. Force index on hot user to prove why index hurts here
            QueryBenchmark hotUserForcedIndex = measureQueryAndPlan(conn, st, "3b. user_id=1 (FORCED idx)", forcedHotIndexSql, false);
            assertThat(hotUserForcedIndex.accessPath()).contains("INDEX RANGE SCAN");

            printPlanTable("[TASK29-INDEX-COMPARISON]",
                    List.of(beforeIndex, afterIndex, hotUserAutoPlan, hotUserForcedIndex));

            // 4. Deep-page Pagination Benchmark on (created_at, id)
            st.execute("CREATE INDEX idx_bench_created_id ON bookings_bench(created_at, id) NOLOGGING");
            gatherStats(st);

            // Determine exact cursor at row #DEEP_OFFSET so OFFSET/FETCH and Keyset return identical 20 rows
            Timestamp cursorTs;
            long cursorId;
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT id, created_at
                    FROM bookings_bench
                    ORDER BY created_at ASC, id ASC
                    OFFSET ? ROWS FETCH NEXT 1 ROWS ONLY
                """)) {
                ps.setLong(1, DEEP_OFFSET - 1);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    cursorId = rs.getLong("id");
                    cursorTs = rs.getTimestamp("created_at");
                }
            }

            String unboundedSql =
                    "SELECT id, user_id, total_amount, status, created_at FROM bookings_bench ORDER BY created_at ASC, id ASC";
            String offsetFetchSql = String.format(
                    "SELECT id, user_id, total_amount, status, created_at FROM bookings_bench " +
                    "ORDER BY created_at ASC, id ASC OFFSET %d ROWS FETCH NEXT %d ROWS ONLY",
                    DEEP_OFFSET, PAGE_SIZE);
            String keysetExplainSql = String.format(
                    "SELECT id, user_id, total_amount, status, created_at FROM bookings_bench " +
                    "WHERE created_at >= TIMESTAMP '%s' AND (created_at > TIMESTAMP '%s' OR id > %d) " +
                    "ORDER BY created_at ASC, id ASC FETCH FIRST %d ROWS ONLY",
                    cursorTs.toString(), cursorTs.toString(), cursorId, PAGE_SIZE);

            QueryBenchmark unboundedBench = measureQueryAndPlan(conn, st, "4a. Unbounded (all rows)", unboundedSql, false);
            QueryBenchmark offsetBench = measureQueryAndPlan(conn, st, "4b. OFFSET " + DEEP_OFFSET + " / FETCH 20", offsetFetchSql, true);

            // Execute Keyset with PreparedStatement + capture its EXPLAIN PLAN
            String keysetPlan = runExplainPlan(st, keysetExplainSql);
            String keysetAccessPath = extractAccessSummary(st);
            long keysetEstimatedRows = extractEstimatedRows(st);

            List<Long> keysetIds = new ArrayList<>(PAGE_SIZE);
            Long beforeGets = readSessionLogicalReads(conn);
            long t0 = System.nanoTime();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT /*+ GATHER_PLAN_STATISTICS */ id, user_id, total_amount, status, created_at
                    FROM bookings_bench
                    WHERE created_at >= ?
                      AND (created_at > ? OR id > ?)
                    ORDER BY created_at ASC, id ASC
                    FETCH FIRST ? ROWS ONLY
                """)) {
                ps.setTimestamp(1, cursorTs);
                ps.setTimestamp(2, cursorTs);
                ps.setLong(3, cursorId);
                ps.setInt(4, PAGE_SIZE);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        keysetIds.add(rs.getLong("id"));
                    }
                }
            }
            double keysetMs = (System.nanoTime() - t0) / 1_000_000.0;
            Long afterGets = readSessionLogicalReads(conn);
            String cursorStats = tryReadDisplayCursor(conn);

            List<Long> offsetIds = fetchIds(conn, offsetFetchSql);
            assertThat(keysetIds).hasSize(PAGE_SIZE).containsExactlyElementsOf(offsetIds);

            QueryBenchmark keysetBench = new QueryBenchmark(
                    "4c. Keyset (created_at, id)",
                    keysetAccessPath,
                    keysetEstimatedRows,
                    keysetIds.size(),
                    formatBufferGets(beforeGets, afterGets, cursorStats),
                    keysetMs,
                    keysetPlan
            );

            System.out.println("\n--- 4c. Keyset (created_at, id) ---\n" + keysetPlan);
            if (cursorStats != null && !cursorStats.isBlank()) {
                System.out.println("[DISPLAY_CURSOR ALLSTATS LAST]\n" + cursorStats);
            }

            assertThat(keysetBench.accessPath()).contains("INDEX");
            assertThat(keysetBench.elapsedMs()).isLessThan(offsetBench.elapsedMs());

            printPlanTable("[TASK29-PAGINATION-COMPARISON]",
                    List.of(unboundedBench, offsetBench, keysetBench));
        }
    }

    private QueryBenchmark measureQueryAndPlan(
            Connection conn,
            Statement st,
            String label,
            String sql,
            boolean retainRows
    ) throws Exception {
        String xplan = runExplainPlan(st, sql);
        String accessPath = extractAccessSummary(st);
        long estimatedRows = extractEstimatedRows(st);

        String taggedSql = sql.replaceFirst("(?i)^SELECT\\s+", "SELECT /*+ GATHER_PLAN_STATISTICS */ ");
        Long getsBefore = readSessionLogicalReads(conn);

        long count = 0;
        List<Long> sampleIds = retainRows ? new ArrayList<>() : null;
        long startNs = System.nanoTime();
        st.setFetchSize(5000);
        try (ResultSet rs = st.executeQuery(taggedSql)) {
            while (rs.next()) {
                count++;
                if (sampleIds != null) {
                    sampleIds.add(rs.getLong(1));
                }
            }
        }
        double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
        Long getsAfter = readSessionLogicalReads(conn);
        String cursorOutput = tryReadDisplayCursor(conn);

        System.out.println("\n--- " + label + " ---");
        System.out.println(xplan);
        if (cursorOutput != null && !cursorOutput.isBlank()) {
            System.out.println("[DISPLAY_CURSOR ALLSTATS LAST]\n" + cursorOutput);
        }

        return new QueryBenchmark(
                label,
                accessPath,
                estimatedRows,
                count,
                formatBufferGets(getsBefore, getsAfter, cursorOutput),
                elapsedMs,
                xplan
        );
    }

    private String runExplainPlan(Statement st, String sql) throws SQLException {
        st.execute("DELETE FROM PLAN_TABLE");
        st.execute("EXPLAIN PLAN FOR " + sql);
        StringBuilder sb = new StringBuilder();
        try (ResultSet rs = st.executeQuery(
                "SELECT PLAN_TABLE_OUTPUT FROM TABLE(DBMS_XPLAN.DISPLAY(NULL, NULL, 'BASIC +ROWS +COST +PREDICATE'))")) {
            while (rs.next()) {
                sb.append(rs.getString(1)).append('\n');
            }
        }
        return sb.toString();
    }

    private String extractAccessSummary(Statement st) throws SQLException {
        List<String> ops = new ArrayList<>();
        try (ResultSet rs = st.executeQuery(
                "SELECT TRIM(OPERATION || ' ' || NVL(OPTIONS, '')) AS op " +
                "FROM PLAN_TABLE WHERE OPERATION IN ('TABLE ACCESS', 'INDEX', 'COUNT', 'WINDOW', 'SORT') ORDER BY ID")) {
            while (rs.next()) {
                ops.add(rs.getString(1));
            }
        }
        return String.join(" -> ", ops);
    }

    private long extractEstimatedRows(Statement st) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT NVL(CARDINALITY, 0) FROM PLAN_TABLE WHERE ID = 1")) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    private List<Long> fetchIds(Connection conn, String sql) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                ids.add(rs.getLong(1));
            }
        }
        return ids;
    }

    private Long readSessionLogicalReads(Connection conn) {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT m.VALUE
                FROM V$MYSTAT m
                JOIN V$STATNAME n ON m.STATISTIC# = n.STATISTIC#
                WHERE n.NAME = 'session logical reads'
            """);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private String tryReadDisplayCursor(Connection conn) {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT PLAN_TABLE_OUTPUT FROM TABLE(DBMS_XPLAN.DISPLAY_CURSOR(NULL, NULL, 'ALLSTATS LAST'))")) {
            StringBuilder sb = new StringBuilder();
            while (rs.next()) {
                String line = rs.getString(1);
                if (line != null && line.contains("no SELECT privilege")) {
                    return null;
                }
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    private String formatBufferGets(Long before, Long after, String cursorOutput) {
        if (before != null && after != null && after >= before) {
            return String.format("%,d", (after - before));
        }
        if (cursorOutput != null && !cursorOutput.isBlank()) {
            return "see DISPLAY_CURSOR";
        }
        return "V$MYSTAT n/a";
    }

    private void printPlanTable(String header, List<QueryBenchmark> rows) {
        System.out.println("\n================ " + header + " ================");
        System.out.printf("%-34s | %-42s | %10s | %10s | %14s | %10s%n",
                "Case", "Access Path", "Est Rows", "Act Rows", "Buffer Gets", "Elapsed(ms)");
        System.out.println("-------------------------------------------------------------------------------------------------------------------------------------------");
        for (QueryBenchmark b : rows) {
            String path = b.accessPath().length() > 42 ? b.accessPath().substring(0, 39) + "..." : b.accessPath();
            System.out.printf("%-34s | %-42s | %10d | %10d | %14s | %10.2f%n",
                    b.label(), path, b.estimatedRows(), b.actualRows(), b.bufferGetsDisplay(), b.elapsedMs());
        }
        System.out.println("===========================================================================================================================================\n");
    }

    private static void gatherStats(Statement st) throws SQLException {
        st.execute("""
            BEGIN
                DBMS_STATS.GATHER_TABLE_STATS(
                    ownname          => USER,
                    tabname          => 'BOOKINGS_BENCH',
                    estimate_percent => DBMS_STATS.AUTO_SAMPLE_SIZE,
                    method_opt       => 'FOR ALL COLUMNS SIZE 254',
                    cascade          => TRUE
                );
            END;
        """);
    }

    private static void dropBenchTableQuietly(Statement st) {
        try {
            st.execute("DROP TABLE bookings_bench PURGE");
        } catch (SQLException ignored) {
        }
    }
}
