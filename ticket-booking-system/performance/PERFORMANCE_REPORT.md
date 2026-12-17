# Ticket Booking System — Performance Engineering & Optimization Report

Every number below comes from a saved test run or JMeter output. Items marked `TODO` have not been measured yet.

---

## 1. Test Environment & Identical Workload Specification

**Environment:** Oracle AI Database 26ai Free (Docker container), Spring Boot, HikariCP `maximum-pool-size=10`. Machine: one local PC with a 6-core CPU and 8 GB RAM; the Docker containers (Oracle) and the Spring Boot app run on it. Whether JMeter ran on the same PC: `TODO`.

| Dimension | Configuration |
| :--- | :--- |
| **Application Runtime** | Spring Boot (`application.yml` active profile: `dev`, port `8080`, `spring.jpa.open-in-view: false`, `hikari.maximum-pool-size: 10` default in `application-dev.yml`) |
| **Database** | Oracle container `ticket_booking_oracle` (service `FREEPDB1`) |
| **Message Broker** | Confluent Kafka KRaft container `ticket_booking_kafka` (`confluentinc/cp-kafka:7.7.0`, consumer group `notification-consumer-group`) |
| **Seeded Dataset (`reset_and_seed.sql`)** | `500` customer accounts (`loaduser*@perf.local`) + `1` admin (`perfadmin@perf.local`), `1` movie, `1` theatre, `1` screen (`1,000` seats), `5` shows (`5,000` `show_seats` reset cleanly before every run) |
| **JMeter Sustained Flow (`ticket-booking-load.jmx`)** | Per iteration: `GET /api/movies` -> `GET /api/shows` -> `GET /api/shows/{id}/seats` -> `POST /api/reservations` -> `POST /api/bookings` -> `POST /api/payments/initiate` (unique UUID idempotency keys; `HTTP 409` treated as expected seat-conflict outcome) |
| **JMeter Spike Flow (`ticket-booking-spike.jmx`)** | `10` baseline users -> `+490` burst threads at `t=30..60s` (`totalDuration=120s`) |

---

## 2. JMeter End-to-End Flow Baseline (Measured `2026-12-04`)

Workload: `GET /api/movies` -> `GET /api/shows` -> `GET /api/shows/{id}/seats` -> `POST /api/reservations` -> `POST /api/bookings` -> `POST /api/payments/initiate` across 5,000 seeded `show_seats`. Throughput is HTTP requests per second across all six steps, not bookings per second.  
Source CSVs: `performance/jmeter/results/run_*.csv` analyzed by [analyze-results.ps1](jmeter/scripts/analyze-results.ps1).

### 2.1 Overall Metrics Across Concurrency Profiles (`hikari.maximum-pool-size=10`)

| Profile | Samples | Throughput (RPS) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | 409 Conflicts (Expected) | 5xx / Net Errors | CPU / Mem / Hikari / Kafka Lag |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- |
| **10 users** (`60s`) | 3,481 | 58.28 | 162.1 | 82 | 599 | 745 | 1 (0.03%) | 0 (0.00%) | `TODO` |
| **50 users** (`60s`) | 3,804 | 63.60 | 724.5 | 741 | 1,316 | 1,603 | 13 (0.34%) | 0 (0.00%) | `TODO` |
| **100 users** (`60s`) | 3,963 | 66.17 | 1,338.5 | 1,239 | 2,546 | 2,954 | 40 (1.01%) | 0 (0.00%) | `TODO` |
| **250 users** (`60s`) | 4,025 | 67.16 | 3,203.7 | 2,833 | 6,277 | 7,319 | 66 (1.64%) | 0 (0.00%) | `TODO` |
| **500 users** (`60s`) | 3,879 | 64.67 | 6,196.8 | 5,965 | 11,861 | 14,676 | 103 (2.66%) | 13 (0.34%) | `TODO` |
| **Spike 10 -> 500** (`120s`) | 6,478 | 54.12 | 2,495.2 | 138 | 14,753 | 15,014 | 10 (0.15%) | 300 (4.63%) | `TODO` |

**What the data shows**

- Throughput stays between 58 and 67 req/s from 10 to 500 users while average latency grows from 162 ms to 6,197 ms. Extra users queue instead of being served faster, so the system has a throughput ceiling near 65 req/s. The pool is not the bottleneck (see the Hikari sweep in 2.3); the exact limiting resource is not identified yet.
- 409 conflicts rise with contention (0.03% to 2.66%). They are expected business outcomes and are reported separately from failures.
- No 5xx or network errors from 10 to 250 users. Errors appear at 500 users (13) and in the spike (300). Their cause has not been analyzed yet.
- Spike percentiles blend the 10-user and 500-user phases, which is why p50 (138 ms) and p95 (14,753 ms) are so far apart.

### 2.2 Baseline Per-Endpoint Latency & Error Breakdown

#### 10 Concurrent Users (`run_10_users.csv`)
| Endpoint | Total | Ok 2xx | 409 Conflict (Exp) | Other 4xx | 5xx / Net | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `GET /api/movies` | 587 | 587 | 0 | 0 | 0 | 22.2 | 13 | 46 | 112 |
| `GET /api/shows` | 587 | 587 | 0 | 0 | 0 | 559.4 | 531 | 741 | 836 |
| `GET /api/shows/{id}/seats` | 578 | 578 | 0 | 0 | 0 | 150.2 | 139 | 229 | 284 |
| `POST /api/reservations` | 577 | 576 | 1 | 0 | 0 | 69.7 | 47 | 122 | 1,204 |
| `POST /api/bookings` | 576 | 576 | 0 | 0 | 0 | 49.8 | 39 | 101 | 240 |
| `POST /api/payments/initiate` | 576 | 576 | 0 | 0 | 0 | 116.4 | 98 | 200 | 559 |

#### 100 Concurrent Users (`run_100_users.csv`)
| Endpoint | Total | Ok 2xx | 409 Conflict (Exp) | Other 4xx | 5xx / Net | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `GET /api/movies` | 708 | 708 | 0 | 0 | 0 | 666.8 | 673 | 987 | 1,318 |
| `GET /api/shows` | 698 | 698 | 0 | 0 | 0 | 1,227.3 | 1,225 | 1,561 | 1,792 |
| `GET /api/shows/{id}/seats` | 683 | 683 | 0 | 0 | 0 | 819.2 | 817 | 1,159 | 1,635 |
| `POST /api/reservations` | 675 | 635 | 40 | 0 | 0 | 1,950.4 | 2,025 | 2,775 | 3,369 |
| `POST /api/bookings` | 608 | 608 | 0 | 0 | 0 | 1,382.8 | 1,406 | 1,908 | 2,352 |
| `POST /api/payments/initiate` | 591 | 591 | 0 | 0 | 0 | 2,130.2 | 2,198 | 2,890 | 3,201 |

#### 500 Concurrent Users (`run_500_users.csv`)
| Endpoint | Total | Ok 2xx | 409 Conflict (Exp) | Other 4xx | 5xx / Net | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `GET /api/movies` | 877 | 877 | 0 | 0 | 0 | 4,307.0 | 4,787 | 8,915 | 10,012 |
| `GET /api/shows` | 781 | 781 | 0 | 0 | 0 | 5,448.3 | 5,419 | 10,467 | 10,945 |
| `GET /api/shows/{id}/seats` | 710 | 710 | 0 | 0 | 0 | 5,338.4 | 5,217 | 9,982 | 10,432 |
| `POST /api/reservations` | 656 | 544 | 103 | 0 | 9 | 8,440.7 | 7,760 | 14,578 | 15,005 |
| `POST /api/bookings` | 480 | 479 | 0 | 0 | 1 | 6,994.5 | 6,394 | 12,088 | 12,962 |
| `POST /api/payments/initiate` | 375 | 372 | 0 | 0 | 3 | 8,854.6 | 7,769 | 14,676 | 14,891 |

#### Spike 10 -> 500 Users (`run_spike_10_to_500.csv`)
| Endpoint | Total | Ok 2xx | 409 Conflict (Exp) | Other 4xx | 5xx / Net | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `GET /api/movies` | 1,524 | 1,524 | 0 | 0 | 0 | 2,590.6 | 63 | 8,556 | 10,532 |
| `GET /api/shows` | 1,275 | 1,203 | 0 | 0 | 72 | 3,812.7 | 873 | 15,003 | 15,013 |
| `GET /api/shows/{id}/seats` | 1,200 | 1,108 | 0 | 0 | 92 | 3,841.3 | 174 | 15,006 | 15,015 |
| `POST /api/reservations` | 938 | 805 | 10 | 0 | 123 | 2,577.7 | 52 | 15,011 | 15,016 |
| `POST /api/bookings` | 778 | 765 | 0 | 0 | 13 | 297.8 | 40 | 97 | 15,011 |
| `POST /api/payments/initiate` | 763 | 763 | 0 | 0 | 0 | 125.3 | 102 | 200 | 616 |

### 2.3 HikariCP Pool Sweep (`100` concurrent threads, `60 s`)

Results from `performance/jmeter/results/hikari_pool_comparison.csv` produced by [run-hikari-experiment.ps1](jmeter/scripts/run-hikari-experiment.ps1):

| Pool size | Throughput (RPS) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg pool acquire (ms) | Oracle DB CPU (s) | 409 conflicts | 5xx errors |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 5 | 52.2 | 1,781.3 | 1,495 | 3,598 | 3,983 | 853.13 | 54.94 | 24 | 0 |
| **10** | **61.6** | **1,497.0** | **1,328** | **3,051** | 4,036 | 677.98 | 83.03 | 26 | 0 |
| 20 | 52.4 | 1,773.1 | 1,697 | 3,376 | 4,422 | 708.80 | 97.54 | 21 | 0 |
| 50 | 36.0 | 2,604.7 | 2,054 | 6,688 | 8,081 | 644.72 | 97.40 | 15 | 0 |

**What the data shows**

- Pool size 10 gave the highest throughput (61.6 req/s) and the lowest average latency, p50 and p95. Pools 5 and 20 were about 15% lower on throughput.
- Pool size 50 was the worst: throughput 42% lower than pool 10 (36.0 vs 61.6 req/s) and p95 more than doubled (6,688 vs 3,051 ms). A larger pool did not add capacity.
- Approximate Oracle CPU per request (`CPU seconds / (RPS x 60 s)`, assuming a full 60 s run): about 17.5 ms at pool 5, 22.5 ms at pool 10, 31.0 ms at pool 20 and 45.1 ms at pool 50. More concurrent sessions cost more database work per request.
- Average pool acquire time stayed between 645 and 853 ms at every size. If the pool itself were the limit, acquire time and throughput would improve as the pool grew. They did not, so the limit sits behind the pool (database and/or machine). Which resource is the limit is not yet measured.
- The earlier 100-user baseline at pool 10 gave 66.17 req/s and p95 2,546 ms versus 61.6 req/s and p95 3,051 ms here, so identical settings vary by roughly 7 to 20% between runs. Differences smaller than that (pool 5 vs pool 20) are within noise.
- `TODO`: repeat each pool size at least 3 times, and snapshot `V$SYSTEM_EVENT` before and after a pool-10 run to see where database time goes.

Post-optimization JMeter comparison after query/fetch tuning on the live endpoints: `TODO`.

---

## 3. Concurrency, Fetch Optimization & Transaction Boundary Audits

### 3.1 Concurrency Invariants (`SeatReservationConcurrencyIntegrationTest`)

Thread setup (from the test code): scenarios 1 and 2 submit 100 customer tasks to a 30-thread pool, scenario 3 submits 50 customer tasks to a 25-thread pool, and scenarios 4 and 5 use 2 threads. So at most 30 customers (25 in scenario 3) are in flight at the same time.

- **100 customer requests for 1 seat** (Strategies A, B, C): 1 winner, 99 `SeatUnavailableException` conflicts, 0 double bookings (`COUNT(*) = 1` in `reservation_seats`).
- **100 customer requests for 5 seats** (Strategies A, B, C): 5 winners, 95 conflicts, 5 distinct seats held.
- **50 customer requests requesting overlapping 2-seat pairs across 10 seats:** 0 partial holds, 0 duplicate seat assignments (`HAVING COUNT(*) > 1` returns 0 rows). Ascending `show_seat_id` locking eliminated the ORA-00060 deadlocks observed under unsorted locking.
- `TODO`: rerun with the thread pool sized to the customer count (100 and 50) if "all customers at once" is to be claimed.

### 3.2 Hibernate N+1 Fix (`ShowMovieFetchExperimentIntegrationTest`, `100 Shows x 100 Distinct Movies`)

#### Measured output (single run)

| Strategy | SQL Queries | Entity Fetches | Managed Entities | Elapsed (ms) | Heap Delta (KB) |
| :--- | ---: | ---: | ---: | ---: | ---: |
| 1. Lazy Loading (N+1) | 101 | 100 | 200 | 318.02 | 6,650 |
| 2. `JOIN FETCH` | 1 | 0 | 200 | 50.16 | 2,045 |
| 3. `@EntityGraph` | 1 | 0 | 200 | 48.50 | 2,045 |
| 4. DTO Projection | 1 | 0 | 0 | 11.74 | 514 |

- Lazy loading issues 1 query for the shows plus 1 per distinct movie: `1 + 100 = 101`.
- DTO projection vs lazy loading: 99.0% fewer SQL queries, about 27x faster (318.02 ms to 11.74 ms), 92.3% lower heap delta, 0 managed entities.
- `JOIN FETCH` and `@EntityGraph`: about 6.3x and 6.6x faster than lazy loading with the same single query.
- Single run per strategy, in one JVM. Heap delta is sensitive to garbage collection, so treat query count and elapsed time as the reliable columns.

#### Warm-run averages (repeated runs)

| Strategy | Warm avg elapsed (ms) | Warm elapsed range (ms) | Warm avg heap delta (KB) |
| :--- | ---: | :--- | ---: |
| 1. Lazy Loading (N+1) | 358.23 | 304.13 - 438.80 | 5,484.4 |
| 2. `JOIN FETCH` | 85.81 | 50.16 - 134.13 | 1,803.4 |
| 3. `@EntityGraph` | 61.04 | 46.10 - 73.79 | 1,990.4 |
| 4. DTO Projection | 12.42 | 11.17 - 13.61 | 385.8 |

- Number of warm runs averaged: `TODO` (state the count).
- DTO projection is about 29x faster than lazy loading on average (358.23 ms vs 12.42 ms), and the ranges do not overlap.
- `JOIN FETCH` and `@EntityGraph` are both roughly 4 to 6x faster than lazy loading; their ranges overlap, so no ranking between them is claimed.
- Heap delta stays in the low megabytes, so this experiment does not show memory pressure.

### 3.3 Transaction & Lock Boundary Audit (Task 32)

`TransactionSynchronizationManager.isActualTransactionActive()` is expected to be `false` during `paymentGateway.initiatePayment`, `refundPayment` and `queryPaymentStatus` (`PaymentService`, `BookingCancellationService`, `PaymentReconciliationService`).

Audit metrics (`TransactionBoundaryAuditIntegrationTest`): `TODO`. Paste the test output for `totalInitiateMs`, `dbConnectionHoldDeltaMs` (`hikaricp.connections.usage`), `txActiveDuringGateway` and `activeHikariDuringGateway`.

---

## 4. Oracle Execution Plans (`EXPLAIN PLAN` and `DBMS_XPLAN`)

### 4.1 Index and pagination comparison (`BookingsQueryPlanAndPaginationExperimentTest`, `BOOKINGS_BENCH`, 5M skewed rows)

Method: the first run (cold cache) was discarded. Runs 1 and 2 were on AC power. Run 3 was on battery power (CPU throttled) and is excluded from the averages. "AC avg" is the mean of runs 1 and 2.

#### Index selectivity and data skew

| Case | Access path | Optimizer cost | Actual rows | Run 1 (AC) ms | Run 2 (AC) ms | Run 3 (battery) ms | AC avg (ms) |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1. `user_id=99999`, before index | `TABLE ACCESS FULL` | 10,332 | 50 | 210.29 | 246.13 | 558.42 | 228.21 |
| 2. `user_id=99999`, after `IDX_BENCH_USER_ID` | `INDEX RANGE SCAN` + `ROWID BATCHED` | 579 | 50 | 4.09 | 3.32 | 208.15 | **3.71** |
| 3. `user_id=1` (30% of rows), optimizer's choice | `TABLE ACCESS FULL` | 10,335 | 1,500,000 | 1,141.76 | 931.48 | 5,124.26 | 1,036.62 |
| 3b. `user_id=1`, index forced | `INDEX RANGE SCAN` + `ROWID BATCHED` | ~959,000 | 1,500,000 | 742.86 | 876.85 | 3,082.87 | 809.86 |

#### Deep pagination (offset 2,000,000)

| Case | Access path | Optimizer cost | Actual rows | Run 1 (AC) ms | Run 2 (AC) ms | Run 3 (battery) ms | AC avg (ms) |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| 4a. Unbounded (all rows) | `INDEX FULL SCAN` + `ROWID` | 52,953 | 5,000,000 | 4,681.99 | 2,583.71 | 8,379.94 | 3,632.85 |
| 4b. `OFFSET 2000000 FETCH 20` | `WINDOW NOSORT STOPKEY` (`INDEX FULL SCAN`) | 21,184 | 20 | 770.92 | 840.90 | 2,864.56 | 805.91 |
| 4c. Keyset `(created_at, id)` | `COUNT STOPKEY` (`INDEX RANGE SCAN`) | 4 | 20 | 9.81 | 7.51 | 118.26 | **8.66** |

The first single run (cold cache) had given 1,803.16 ms for case 1 and 8.63 ms for case 2. The cold first run is not representative of steady-state behavior, so the warm numbers above replace it.

Buffer gets could not be captured (`V$MYSTAT n/a`): `TODO` after granting the test user access to `V$MYSTAT` and `V$STATNAME`.

### 4.2 Execution plans

The plans below were captured on the first run. Optimizer costs differ slightly between runs (for example 607 vs 579 for case 2, 53,373 vs 52,953 for case 4a).

**1. `user_id = 99999` BEFORE index (`Plan hash value: 3715854922`)**

```text
-----------------------------------------------------------------
| Id  | Operation         | Name           | Rows  | Cost (%CPU)|
-----------------------------------------------------------------
|   0 | SELECT STATEMENT  |                |   904 | 10332   (1)|
|*  1 |  TABLE ACCESS FULL| BOOKINGS_BENCH |   904 | 10332   (1)|
-----------------------------------------------------------------
   1 - filter("USER_ID"=99999)
```

**2. `user_id = 99999` AFTER `IDX_BENCH_USER_ID` (`Plan hash value: 3853787029`)**

```text
--------------------------------------------------------------------------------------
| Id  | Operation                           | Name              | Rows  | Cost (%CPU)|
--------------------------------------------------------------------------------------
|   0 | SELECT STATEMENT                    |                   |   886 |   607   (0)|
|   1 |  TABLE ACCESS BY INDEX ROWID BATCHED| BOOKINGS_BENCH    |   886 |   607   (0)|
|*  2 |   INDEX RANGE SCAN                  | IDX_BENCH_USER_ID |   886 |     4   (0)|
--------------------------------------------------------------------------------------
   2 - access("USER_ID"=99999)
```

**3. Hot `user_id = 1`, optimizer's choice (`Plan hash value: 3715854922`) and forced index (`Plan hash value: 3853787029`)**

```text
| Id  | Operation          | Name           | Rows  | Cost (%CPU)|
|   0 | SELECT STATEMENT   |                | 1504K | 10335   (1)|
|*  1 |  TABLE ACCESS FULL | BOOKINGS_BENCH | 1504K | 10335   (1)|
   1 - filter("USER_ID"=1)

| Id  | Operation                           | Name              | Rows  | Cost (%CPU)|
|   0 | SELECT STATEMENT                    |                   | 1504K | 1027K   (1)|
|   1 |  TABLE ACCESS BY INDEX ROWID BATCHED| BOOKINGS_BENCH    | 1504K | 1027K   (1)|
|*  2 |   INDEX RANGE SCAN                  | IDX_BENCH_USER_ID | 1504K |  3127   (1)|
   2 - access("USER_ID"=1)
```

**4a. Unbounded (`Plan hash value: 2886428717`)**

```text
| Id  | Operation                   | Name               | Rows  | Cost (%CPU)|
|   0 | SELECT STATEMENT            |                    | 5000K | 53373   (1)|
|   1 |  TABLE ACCESS BY INDEX ROWID| BOOKINGS_BENCH     | 5000K | 53373   (1)|
|   2 |   INDEX FULL SCAN           | IDX_BENCH_CREATED_ID| 5000K | 17581   (1)|
```

**4b. `OFFSET 2000000 / FETCH 20` (`Plan hash value: 3452131421`)**

```text
| Id  | Operation                    | Name                | Rows  | Cost (%CPU)|
|   0 | SELECT STATEMENT             |                     | 2000K | 21352   (1)|
|*  1 |  VIEW                        |                     | 2000K | 21352   (1)|
|*  2 |   WINDOW NOSORT STOPKEY      |                     | 5000K | 21352   (1)|
|   3 |    TABLE ACCESS BY INDEX ROWID| BOOKINGS_BENCH     | 5000K | 21352   (1)|
|   4 |     INDEX FULL SCAN          | IDX_BENCH_CREATED_ID| 2000K |  7034   (1)|
   1 - filter("rowlimit_$$_rownumber"<=2000020 AND "rowlimit_$$_rownumber">2000000)
   2 - filter(ROW_NUMBER() OVER ( ORDER BY "CREATED_AT","ID")<=2000020)
```

**4c. Keyset on `(created_at, id)` (`Plan hash value: 2180175629`)**

```text
| Id  | Operation                    | Name                | Rows  | Cost (%CPU)|
|   0 | SELECT STATEMENT             |                     |    20 |     4   (0)|
|*  1 |  COUNT STOPKEY               |                     |       |            |
|   2 |   VIEW                       |                     |    20 |     4   (0)|
|   3 |    TABLE ACCESS BY INDEX ROWID| BOOKINGS_BENCH     |    20 |     4   (0)|
|*  4 |     INDEX RANGE SCAN         | IDX_BENCH_CREATED_ID|       |     3   (0)|
   1 - filter(ROWNUM<=20)
   4 - access("CREATED_AT">=TIMESTAMP' 2026-01-03 07:33:20.000000000')
       filter("CREATED_AT">TIMESTAMP' 2026-01-03 07:33:20.000000000' OR "ID">2000000)
```

### 4.3 Reading the results

- **Selective query (`user_id = 99999`):** the full scan reads the whole 5M-row table to return 50 rows. With the index, Oracle goes straight to the matching index entries and fetches about 50 rows by rowid. Warm average time fell from 228.21 ms to 3.71 ms (about 60x) and cost from 10,332 to 579 (about 18x).
- **Estimate vs actual:** for `user_id = 99999` the optimizer estimated about 900 rows and 50 came back. For the hot `user_id = 1` it estimated 1,504,872 against 1,500,000 actual. The accurate hot-user estimate alongside a loose estimate for a normal user is consistent with a histogram that captures the hot value; this is unverified (`TODO`: check `DBA_TAB_COL_STATISTICS`).
- **Hot user (30% of rows):** the optimizer chose a full scan, and its cost for the forced index plan was about 93x higher (about 959,000 vs 10,335). Wall-clock time did not follow the cost model: in all three recorded runs the forced index plan finished first (AC average 809.86 ms vs 1,036.62 ms, about 1.28x faster; battery run 3,082.87 ms vs 5,124.26 ms). Possible reasons, both unverified: the table and index were cached in memory, so random reads cost less than the cost model assumes, and returning 1.5M rows to the client dominates the elapsed time. `TODO`: capture buffer gets and check the index clustering factor.
- **Pagination:** `OFFSET 2000000` must walk about 2,000,020 index entries and discard 2,000,000 of them (805.91 ms average). Keyset pagination seeks directly to the last-seen `(created_at, id)` and reads 20 rows (8.66 ms average, about 93x faster than offset; cost 4 vs 21,184). The unbounded query (3,632.85 ms average) returns all 5M rows and is shown only as the baseline to avoid. Keyset pagination cannot jump to an arbitrary page number.
- **Power state matters:** the battery runs were slower than the AC averages by 2.4x to 56x, and the fastest queries were hit hardest (case 2: 208.15 ms vs 3.71 ms). All benchmark numbers in this report should come from runs on AC power.

### 4.4 Live runtime cursor plans under load

`TODO`. Capture `DBMS_XPLAN.DISPLAY_CURSOR` output (`ALLSTATS LAST`) for `GET /api/shows`, `GET /api/shows/{id}/seats` and `POST /api/reservations` while a JMeter run is active.

---

## 5. Exact Commands to Reproduce Every Result & Fill Placeholders

Run all commands from the Maven project root:
```powershell
cd <repo-root>/ticket-booking-system
```

### 5.1 Start Infrastructure & Seed Database
```powershell
docker compose up -d
powershell -ExecutionPolicy Bypass -File .\performance\jmeter\scripts\seed-and-reset.ps1
```

### 5.2 Run Full JMeter Baseline / Post-Optimization Suite (`10, 50, 100, 250, 500, Spike`)
*(Ensure Spring Boot app is running on `localhost:8080` before executing.)*
```powershell
powershell -ExecutionPolicy Bypass -File .\performance\jmeter\scripts\run-all-profiles.ps1
```
To re-analyze any saved CSVs (`Avg`, `p50`, `p95`, `p99`, `RPS`, `409` vs `5xx`):
```powershell
powershell -ExecutionPolicy Bypass -Command "& '.\performance\jmeter\scripts\analyze-results.ps1' -CsvFiles @('.\performance\jmeter\results\run_10_users.csv','.\performance\jmeter\results\run_50_users.csv','.\performance\jmeter\results\run_100_users.csv','.\performance\jmeter\results\run_250_users.csv','.\performance\jmeter\results\run_500_users.csv','.\performance\jmeter\results\run_spike_10_to_500.csv')"
```

### 5.3 Run Automated HikariCP Pool Experiment (`5, 10, 20, 50`) + Actuator + CPU/Mem + Kafka Lag
*(Stop any existing process on port `8080` first; the script packages the JAR, launches each pool size cleanly, polls Actuator/Docker/Kafka/Oracle locks, and writes `performance/jmeter/results/hikari_pool_comparison.csv`.)*
```powershell
powershell -ExecutionPolicy Bypass -File .\performance\jmeter\scripts\run-hikari-experiment.ps1
```

### 5.4 Standalone Live Probes (During Any JMeter Run)

1. **HikariCP Active / Idle / Pending / Acquire Time (Actuator):**
```powershell
$jwt = (Get-Content -Raw .\performance\jmeter\data\admin_token.txt).Trim()
foreach ($m in @('hikaricp.connections.active','hikaricp.connections.idle','hikaricp.connections.pending','hikaricp.connections.acquire')) {
    Invoke-RestMethod -Uri "http://localhost:8080/actuator/metrics/$m" -Headers @{ Authorization = "Bearer $jwt" } | ConvertTo-Json -Depth 4
}
```

2. **Container CPU & Memory (Oracle & Kafka) + Spring Boot Process Memory:**
```powershell
docker stats --no-stream --format "table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}\t{{.MemPerc}}" ticket_booking_oracle ticket_booking_kafka
Get-Process java | Select-Object Id, CPU, @{Name='WorkingSetMB';Expression={[Math]::Round($_.WorkingSet64/1MB,1)}}
```

3. **Kafka Consumer Lag (`notification-consumer-group`):**
```powershell
docker exec ticket_booking_kafka kafka-consumer-groups --bootstrap-server localhost:9092 --describe --group notification-consumer-group
```

4. **Oracle Active Transactions (`V$TRANSACTION`), Row Locks (`V$LOCK`), DB CPU & Top `V$SQL`:**
```powershell
Get-Content .\performance\jmeter\scripts\inspect_oracle_locks.sql -Raw | docker exec -i ticket_booking_oracle sqlplus -s system/TicketSecret123@localhost:1521/FREEPDB1
```

5. **Live Runtime Execution Plans (`DBMS_XPLAN.DISPLAY_CURSOR`) for Hot SQL IDs:**
```powershell
@'
SET LINESIZE 220 PAGESIZE 200 TRIMSPOOL ON;
SELECT sql_id, child_number, executions, ROUND(elapsed_time/1000,2) AS elapsed_ms, SUBSTR(sql_text,1,80) AS sql_preview
FROM v$sql
WHERE parsing_schema_name = 'TICKET_USER' AND executions > 0
ORDER BY elapsed_time DESC FETCH FIRST 10 ROWS ONLY;
-- Replace <SQL_ID> with a sql_id from above:
-- SELECT * FROM TABLE(DBMS_XPLAN.DISPLAY_CURSOR('<SQL_ID>', NULL, 'ALLSTATS LAST'));
EXIT;
'@ | docker exec -i ticket_booking_oracle sqlplus -s system/TicketSecret123@localhost:1521/FREEPDB1
```

### 5.5 Re-Run Integration Benchmarks (Tasks 28, 29, 32)
```powershell
.\mvnw.cmd test "-Dtest=ShowMovieFetchExperimentIntegrationTest"
.\mvnw.cmd test "-Dtest=BookingsQueryPlanAndPaginationExperimentTest"
.\mvnw.cmd test "-Dtest=TransactionBoundaryAuditIntegrationTest"
```
