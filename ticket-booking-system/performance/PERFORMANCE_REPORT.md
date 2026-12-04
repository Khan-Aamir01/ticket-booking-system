# Ticket Booking System — Performance Engineering & Optimization Report

> **Scope:** Baseline vs. post-optimization benchmark template pre-filled with **only measured data** collected on `2026-12-04`. Unmeasured cells are marked `<MEASURE: ...>` so no metrics are fabricated or extrapolated.

---

## 1. Test Environment & Identical Workload Specification

| Dimension | Configuration |
| :--- | :--- |
| **Application Runtime** | Spring Boot (`application.yml` active profile: `dev`, port `8080`, `spring.jpa.open-in-view: false`, `hikari.maximum-pool-size: 10` default in `application-dev.yml`) |
| **Database** | Oracle Free 23c container `ticket_booking_oracle` (`gvenzl/oracle-free:23-slim-faststart`, service `FREEPDB1`) |
| **Message Broker** | Confluent Kafka KRaft container `ticket_booking_kafka` (`confluentinc/cp-kafka:7.7.0`, consumer group `notification-consumer-group`) |
| **Seeded Dataset (`reset_and_seed.sql`)** | `500` customer accounts (`loaduser*@perf.local`) + `1` admin (`perfadmin@perf.local`), `1` movie, `1` theatre, `1` screen (`1,000` seats), `5` shows (`5,000` `show_seats` reset cleanly before every run) |
| **JMeter Sustained Flow (`ticket-booking-load.jmx`)** | Per iteration: `GET /api/movies` -> `GET /api/shows` -> `GET /api/shows/{id}/seats` -> `POST /api/reservations` -> `POST /api/bookings` -> `POST /api/payments/initiate` (unique UUID idempotency keys; `HTTP 409` treated as expected seat-conflict outcome) |
| **JMeter Spike Flow (`ticket-booking-spike.jmx`)** | `10` baseline users -> `+490` burst threads at `t=30..60s` (`totalDuration=120s`) |

---

## 2. Measured Baseline Load Sweep (Task 31, `2026-12-04`)

Source CSVs: `performance/jmeter/results/run_*.csv` analyzed by [analyze-results.ps1](jmeter/scripts/analyze-results.ps1).  
*(Note: System CPU/Memory, Hikari pool metrics, and Kafka lag were not captured during the initial Task 31 runs and retain `<MEASURE>` placeholders until captured under the identical sweep.)*

### 2.1 Overall Metrics Across Concurrency Profiles (Baseline `hikari.maximum-pool-size=10`)

| Load Profile | Duration (s) | Samples | Throughput (RPS) | Avg Latency (ms) | p50 Latency (ms) | p95 Latency (ms) | p99 Latency (ms) | 409 Business Conflicts (Expected) | 5xx / Network Error Rate | App CPU / Mem | Oracle CPU / Mem | Max Active DB Conns | Avg / Max Hikari Acquire (ms) | Kafka Consumer Lag |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- | :--- | :--- | :--- | :--- |
| **10 users** (`ramp=5s`) | 59.7 | 3,481 | 58.28 | 162.1 | 82 | 599 | 745 | 1 (0.03%) | 0 (0.00%) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **50 users** (`ramp=10s`) | 59.8 | 3,804 | 63.60 | 724.5 | 741 | 1,316 | 1,603 | 13 (0.34%) | 0 (0.00%) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **100 users** (`ramp=15s`) | 59.9 | 3,963 | 66.17 | 1,338.5 | 1,239 | 2,546 | 2,954 | 40 (1.01%) | 0 (0.00%) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **250 users** (`ramp=20s`) | 59.9 | 4,025 | 67.16 | 3,203.7 | 2,833 | 6,277 | 7,319 | 66 (1.64%) | 0 (0.00%) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **500 users** (`ramp=30s`) | 60.0 | 3,879 | 64.67 | 6,196.8 | 5,965 | 11,861 | 14,676 | 103 (2.66%) | 13 (0.34%) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **Spike 10 -> 500** (`120s`) | 119.7 | 6,478 | 54.12 | 2,495.2 | 138 | 14,753 | 15,014 | 10 (0.15%) | 300 (4.63%) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |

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

---

## 3. Baseline vs. Optimization Comparison Template (Identical `100`-User Workload)

Fill each `<MEASURE: ...>` row using identical JMeter parameters (`100` threads, `60s`, seeded DB reset via `seed-and-reset.ps1`).  
The **HikariCP Pool Sweep** table maps directly to `performance/jmeter/results/hikari_pool_comparison.csv` produced by [run-hikari-experiment.ps1](jmeter/scripts/run-hikari-experiment.ps1).

| Optimization Stage / Configuration | Throughput (RPS) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | 5xx Error Rate | 409 Conflicts (Exp) | App CPU / Mem (MB) | Oracle DB CPU (s) / Container CPU% / Mem (MB) | Max Active / Min Idle / Max Pending DB Conns | Avg / Max Hikari Acquire (ms) | Max Kafka Lag (`notification-consumer-group`) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- | :--- | :--- | :--- | :--- |
| **Baseline** (`hikari.max=10`, `ramp=15s`, `run_100_users.csv`) | 66.17 | 1,338.5 | 1,239 | 2,546 | 2,954 | 0 (0.00%) | 40 (1.01%) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **Opt 1a: HikariCP `max=5`** (`ramp=10s`) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **Opt 1b: HikariCP `max=10`** (`ramp=10s`) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **Opt 1c: HikariCP `max=20`** (`ramp=10s`) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **Opt 1d: HikariCP `max=50`** (`ramp=10s`) | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **Opt 2: Fetch Strategy Fix (`JOIN FETCH` / DTO Projection)** | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **Opt 3: Index & Keyset Pagination Tuning** | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |
| **Opt 4: Combined Best Pool + Query Tuning** | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` | `<MEASURE>` |

### 3.1 Measured Micro-Benchmark: Hibernate Fetch Optimization (Task 28, `100 Shows x 100 Distinct Movies`)

Observed output from `ShowMovieFetchExperimentIntegrationTest`:

| Strategy | SQL Queries | EntityFetches | ManagedEntities | Elapsed (ms) | HeapDelta (KB) |
| :--- | ---: | ---: | ---: | ---: | ---: |
| 1. Lazy Loading (N+1) | 140 | 100 | 200 | 373.36 | 6,671 |
| 2. `JOIN FETCH` | 1 | 0 | 200 | 80.32 | 1,653 |
| 3. `@EntityGraph` | 1 | 0 | 200 | 64.20 | 2,045 |
| 4. DTO Projection | 1 | 0 | 0 | 11.48 | 512 |

### 3.2 Transaction & Lock Boundary Audit (Task 32)
- `TransactionSynchronizationManager.isActualTransactionActive()` is `false` during `paymentGateway.initiatePayment`, `refundPayment`, and `queryPaymentStatus` (`PaymentService`, `BookingCancellationService`, `PaymentReconciliationService`).
- **Transaction Audit Integration Metrics (`TransactionBoundaryAuditIntegrationTest`):**
  - `totalInitiateMs`: `<MEASURE>`
  - `dbConnectionHoldDeltaMs` (`hikaricp.connections.usage`): `<MEASURE>`
  - `txActiveDuringGateway`: `<MEASURE>`
  - `activeHikariDuringGateway`: `<MEASURE>`

---

## 4. Oracle Execution Plans (`EXPLAIN PLAN` & `DBMS_XPLAN`)

### 4.1 Measured Execution Plans from Task 29 (`BOOKINGS_BENCH`, 5M Skewed Rows)

**1. Selective `user_id = 99999` BEFORE Index (`Plan hash value: 3715854922`):**
```text
-----------------------------------------------------------------
| Id  | Operation         | Name           | Rows  | Cost (%CPU)|
-----------------------------------------------------------------
|   0 | SELECT STATEMENT  |                |   895 | 10332   (1)|
|*  1 |  TABLE ACCESS FULL| BOOKINGS_BENCH |   895 | 10332   (1)|
-----------------------------------------------------------------

Predicate Information (identified by operation id):
---------------------------------------------------
   1 - filter("USER_ID"=99999)
```

**2. Selective `user_id = 99999` AFTER `IDX_BENCH_USER_ID` (`Plan hash value: 3853787029`):**
```text
--------------------------------------------------------------------------------------
| Id  | Operation                           | Name              | Rows  | Cost (%CPU)|
--------------------------------------------------------------------------------------
|   0 | SELECT STATEMENT                    |                   |   886 |   573   (0)|
|   1 |  TABLE ACCESS BY INDEX ROWID BATCHED| BOOKINGS_BENCH    |   886 |   573   (0)|
|*  2 |   INDEX RANGE SCAN                  | IDX_BENCH_USER_ID |   886 |     4   (0)|
--------------------------------------------------------------------------------------

Predicate Information (identified by operation id):
---------------------------------------------------
   2 - access("USER_ID"=99999)
```

**3. Hot Skewed `user_id = 1` (30% rows) & Deep Pagination (`OFFSET 2,000,000` vs Keyset `(created_at, id)`):**
```text
<MEASURE: Paste Task 29 [TASK29-INDEX-COMPARISON], hot user forced vs auto plans, and pagination DBMS_XPLAN output here after running BookingsQueryPlanAndPaginationExperimentTest>
```

**4. Live Runtime Cursor Plans (`DBMS_XPLAN.DISPLAY_CURSOR`) for Hot API Queries Under Load:**
```text
<MEASURE: Capture live plans for GET /api/shows, GET /api/shows/{id}/seats, and POST /api/reservations using Section 5.4 SQL below>
```

---

## 5. Exact Commands to Reproduce Every Result & Fill Placeholders

Run all commands from the Maven project root:
```powershell
cd "c:\Users\aamir\OneDrive\Desktop\Aamir\Ticket Booking System\ticket-booking-system"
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
