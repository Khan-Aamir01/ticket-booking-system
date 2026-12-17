# Ticket Booking & Reservation Engine

A high-concurrency **Modular Monolith** ticket booking backend built with **Java 21**, **Spring Boot 3.3.5**, **Oracle Database 23c Free**, **Flyway**, **Apache Kafka (KRaft)**, and **Micrometer / Actuator**. Engineered around zero double-booking guarantees, strict transaction boundaries outside external payment I/O, transactional outbox delivery, and SQL/JVM performance observability.

---

## Architecture Overview

- **Layered Modular Monolith:** Requests flow through `CorrelationIdFilter` (MDC tracing) -> `LoginRateLimitFilter` -> `JwtAuthenticationFilter` (`SecurityConfig` stateless RBAC) -> REST controllers (`ApiResponse<T>` / `ApiError`) -> service & strategy orchestrators (`StateTransitionEnforcer`, `open-in-view: false`) -> Spring Data JPA / HikariCP -> Oracle 23c (`V1`–`V25` Flyway migrations).
- **Concurrency Engine (`SeatReservationStrategy`):** Supports pluggable `JVM_REENTRANT_LOCK` (Strategy A), `PESSIMISTIC_WRITE` with ascending ID sorting (Strategy B), and default **Atomic Conditional `UPDATE`** (`CONDITIONAL_UPDATE`, Strategy C) for single-statement all-or-nothing seat holds.
- **Payment Isolation & Compensation:** `PaymentService` splits each attempt into a short Phase 1 DB Tx (`INITIATED`), external `PaymentGateway` I/O strictly outside any DB transaction (`TransactionSynchronizationManager.isActualTransactionActive() == false`), and a short Phase 3 conditional settlement Tx—automatically rolling back and issuing an outside-Tx refund (`REFUND_REQUIRED` -> `PaymentRefund` -> `REFUNDED`) if a hold expires or seats are reassigned before settlement.
- **Transactional Outbox & Idempotent Kafka Consumer:** Domain transactions persist events atomically to `outbox_events`. `OutboxPublisherService` claims pending rows via Oracle `FOR UPDATE SKIP LOCKED`, waits for Kafka broker ACK, and stamps `published_at`. `NotificationConsumer` deduplicates against `processed_events` (`UNIQUE (event_id)`) before manual offset acknowledgment.

### Detailed Documentation
- [System Architecture & Sequence Diagrams](ticket-booking-system/docs/architecture.md)
- [Database Design, ER Diagram & Index Rationale](ticket-booking-system/docs/database-design.md)
- [REST API Reference](ticket-booking-system/docs/api-documentation.md)
- [Concurrency Analysis (Strategies A, B, C)](ticket-booking-system/docs/concurrency-analysis.md)
- [Performance Report & Reproduction Runbook](ticket-booking-system/performance/PERFORMANCE_REPORT.md)

---

## Setup Instructions

### Prerequisites
- **Java 21** (Maven Wrapper `mvnw.cmd` / `./mvnw` included)
- **Docker Desktop** (for Oracle 23c Free and Apache Kafka KRaft)
- **Apache JMeter 5.6+** on `PATH` (for load tests)

### 1. Start Infrastructure (`docker compose up`)
Run from the **repository root** (where `docker-compose.yml` starts both `ticket_booking_oracle` and `ticket_booking_kafka`):
```powershell
cd <repo-root>
docker compose up -d
docker compose ps
```
*(Wait until both `ticket_booking_oracle` and `ticket_booking_kafka` report `healthy`.)*

### 2. Run the Application
Run from `ticket-booking-system/` (defaults to Spring profile `dev` on port `8080`, automatically applying Flyway migrations `V1`–`V25`):
```powershell
cd <repo-root>/ticket-booking-system
.\mvnw.cmd spring-boot:run
```
Verify health:
```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
```

### 2b. Run the React Client (Optional UI on `localhost:5173`)
```powershell
cd <repo-root>/ticket-booking-system/frontend
npm install
npm run dev
```
Open `http://localhost:5173` (Vite proxies `/api` requests to `http://localhost:8080`).

### 3. Run the Test Suite
Tests use Testcontainers (`gvenzl/oracle-free:23-slim-faststart`) and `@ActiveProfiles("test")`:
```powershell
.\mvnw.cmd test
```
Or run the live end-to-end workflow smoke script against a running server on port `8080`:
```powershell
powershell -ExecutionPolicy Bypass -File .\test-apis.ps1
```

---

## API Examples

### Register & Login (`curl`)
```bash
# 1. Register a customer
curl -s -X POST http://localhost:8080/api/auth/register \
  -H "Content-Type: application/json" \
  -d '{
    "email": "alice@example.com",
    "password": "Password@123",
    "fullName": "Alice Kumar",
    "phone": "+919876543210"
  }'

# 2. Login and extract JWT token
TOKEN=$(curl -s -X POST http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"alice@example.com","password":"Password@123"}' \
  | jq -r '.data.token')
```

### Browse Catalog & Seat Availability
```bash
curl -s "http://localhost:8080/api/movies?page=0&size=10"
curl -s "http://localhost:8080/api/shows?movieId=1"
curl -s "http://localhost:8080/api/shows/1/seats"
```

### Reserve Seats -> Create Booking -> Initiate Payment
```bash
# 3. Atomically hold seats (returns 409 CONFLICT if any requested seat is taken)
curl -s -X POST http://localhost:8080/api/reservations \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "showId": 1,
    "showSeatIds": [101, 102],
    "idempotencyKey": "res-550e8400-e29b-41d4-a716-446655440000"
  }'

# 4. Create PENDING_PAYMENT booking from reservationId
curl -s -X POST http://localhost:8080/api/bookings \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "reservationId": 1,
    "idempotencyKey": "bkg-550e8400-e29b-41d4-a716-446655440001"
  }'

# 5. Initiate payment (gateway call runs outside DB transactions)
curl -s -X POST http://localhost:8080/api/payments/initiate \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "bookingId": 1,
    "paymentMethod": "CARD",
    "idempotencyKey": "pay-550e8400-e29b-41d4-a716-446655440002",
    "currency": "INR"
  }'
```

---

## How to Run Concurrency Tests, Benchmarks & JMeter

### Concurrency Integration Tests (Strategies A, B, C)
```powershell
# Run all @Tag("concurrency") tests against Testcontainers Oracle
.\mvnw.cmd test "-Dgroups=concurrency"

# Run specific concurrency, transaction-audit, fetch, or query-plan experiments
.\mvnw.cmd test "-Dtest=SeatReservationConcurrencyIntegrationTest"
.\mvnw.cmd test "-Dtest=TransactionBoundaryAuditIntegrationTest"
.\mvnw.cmd test "-Dtest=ShowMovieFetchExperimentIntegrationTest"
.\mvnw.cmd test "-Dtest=BookingsQueryPlanAndPaginationExperimentTest"
```

### JMeter Load Profiles (10, 50, 100, 250, 500 Users + 10 -> 500 Spike)
With Docker containers and Spring Boot running on `localhost:8080`, execute:
```powershell
powershell -ExecutionPolicy Bypass -File .\performance\jmeter\scripts\run-all-profiles.ps1
```
This resets and seeds Oracle (`seed-and-reset.ps1` + `reset_and_seed.sql`), generates pre-authenticated JWTs in `performance/jmeter/data/users_tokens.csv`, runs non-GUI JMeter plans, saves CSVs + HTML dashboards under `performance/jmeter/results/`, and separates expected `409 Conflict` business rejections from `5xx` errors via `analyze-results.ps1`.

### HikariCP Pool Size Experiment (`5, 10, 20, 50`)
Stop any existing app on port `8080`, then run:
```powershell
powershell -ExecutionPolicy Bypass -File .\performance\jmeter\scripts\run-hikari-experiment.ps1
```

---

## Benchmark Results (Measured Only)

**Environment:** one local PC (6-core CPU, 8 GB RAM) running the Docker containers (Oracle, Kafka) and the Spring Boot app. Items marked `TODO` have not been measured yet.

### 1. JMeter End-to-End Flow Baseline (`hikari.maximum-pool-size=10`, Measured `2026-12-04`)
Workload: `GET /api/movies` -> `GET /api/shows` -> `GET /api/shows/{id}/seats` -> `POST /api/reservations` -> `POST /api/bookings` -> `POST /api/payments/initiate` across `5,000` seeded `show_seats`:

| Profile | Samples | Throughput (RPS) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | 409 Conflicts (Expected) | 5xx / Net Errors | CPU / Mem / Hikari / Kafka Lag |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- |
| **10 users** (`60s`) | 3,481 | 58.28 | 162.1 | 82 | 599 | 745 | 1 (0.03%) | 0 (0.00%) | `TODO` |
| **50 users** (`60s`) | 3,804 | 63.60 | 724.5 | 741 | 1,316 | 1,603 | 13 (0.34%) | 0 (0.00%) | `TODO` |
| **100 users** (`60s`) | 3,963 | 66.17 | 1,338.5 | 1,239 | 2,546 | 2,954 | 40 (1.01%) | 0 (0.00%) | `TODO` |
| **250 users** (`60s`) | 4,025 | 67.16 | 3,203.7 | 2,833 | 6,277 | 7,319 | 66 (1.64%) | 0 (0.00%) | `TODO` |
| **500 users** (`60s`) | 3,879 | 64.67 | 6,196.8 | 5,965 | 11,861 | 14,676 | 103 (2.66%) | 13 (0.34%) | `TODO` |
| **Spike 10 -> 500** (`120s`) | 6,478 | 54.12 | 2,495.2 | 138 | 14,753 | 15,014 | 10 (0.15%) | 300 (4.63%) | `TODO` |

- Throughput stays between 58 and 67 req/s from 10 to 500 users while average latency rises from 162 ms to 6,197 ms, so extra users queue instead of being served faster.
- No 5xx or network errors from 10 to 250 users. The 13 errors at 500 users and 300 in the spike have not been analyzed yet.

#### HikariCP Pool Sweep (`5, 10, 20, 50`; 100 concurrent threads, `60s`)

| Pool Size | Throughput (RPS) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg Pool Acquire (ms) | Oracle DB CPU (s) | 409 Conflicts | 5xx Errors |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 5 | 52.2 | 1,781.3 | 1,495 | 3,598 | 3,983 | 853.13 | 54.94 | 24 | 0 |
| **10** | **61.6** | **1,497.0** | **1,328** | **3,051** | 4,036 | 677.98 | 83.03 | 26 | 0 |
| 20 | 52.4 | 1,773.1 | 1,697 | 3,376 | 4,422 | 708.80 | 97.54 | 21 | 0 |
| 50 | 36.0 | 2,604.7 | 2,054 | 6,688 | 8,081 | 644.72 | 97.40 | 15 | 0 |

- A pool of **10** gave the best throughput and p95. A pool of **50** cut throughput by **42%** (61.6 -> 36.0 req/s) and more than doubled p95 (3,051 -> 6,688 ms).
- Average pool acquire time stayed between 645 and 853 ms at every size, so the limit sits behind the pool (database and/or machine), not in the pool itself. The exact limiting resource is not yet measured.
- **Post-optimization JMeter comparison** (query/fetch tuning applied to live endpoints, combined stack): `TODO`.

### 2. Concurrency Invariants (`SeatReservationConcurrencyIntegrationTest`)
Scenarios 1 and 2 submit **100 customer requests to a 30-thread pool**, and scenario 3 submits **50 customer requests to a 25-thread pool**, so at most 30 (25) customers are in flight at once.
- **100 customer requests on 1 seat** (Strategies A, B, C): **1 winner, 99 `SeatUnavailableException` conflicts, 0 double bookings** (`COUNT(*) = 1` in `reservation_seats`).
- **100 customer requests on 5 seats** (Strategies A, B, C): **5 winners, 95 conflicts, 5 distinct seats held**.
- **50 customer requests for overlapping 2-seat pairs across 10 seats:** **0 partial holds, 0 duplicate seat assignments** (`HAVING COUNT(*) > 1` -> `0` rows); ascending `show_seat_id` locking eliminated `ORA-00060` deadlocks observed under unsorted locking.

### 3. Hibernate N+1 Fix (`ShowMovieFetchExperimentIntegrationTest`, 100 Shows x 100 Movies)

| Strategy | SQL Queries | Entity Fetches | Managed Entities | Warm Avg (ms) | Warm Range (ms) | Warm Avg Heap Delta (KB) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| Lazy Loading (N+1) | 101 | 100 | 200 | 358.23 | 304.13 - 438.80 | 5,484.4 |
| `JOIN FETCH` | 1 | 0 | 200 | 85.81 | 50.16 - 134.13 | 1,803.4 |
| `@EntityGraph` | 1 | 0 | 200 | 61.04 | 46.10 - 73.79 | 1,990.4 |
| **DTO Projection** | **1** | 0 | **0** | **12.42** | 11.17 - 13.61 | **385.8** |

- **DTO Projection vs lazy loading:** **-99.0% SQL queries** (101 -> 1), **~29x faster** on warm averages (358.23 ms -> 12.42 ms), **-93.0% heap delta**, `0` managed entities.
- `JOIN FETCH` and `@EntityGraph` are both roughly 4 to 6x faster than lazy loading; their ranges overlap, so no ranking between them is claimed.
- Number of warm runs averaged: `TODO`.

### 4. Oracle 5M-Row Query Plan Comparison (`BookingsQueryPlanAndPaginationExperimentTest`)
Method: the first (cold-cache) run was discarded and the two AC-power runs are averaged. A third run on battery power was throttled and is excluded. Full plans and per-run times are in [PERFORMANCE_REPORT.md](ticket-booking-system/performance/PERFORMANCE_REPORT.md).

| Case | Access Path | Optimizer Cost | Actual Rows | AC Avg (ms) |
| :--- | :--- | ---: | ---: | ---: |
| `user_id = 99999` BEFORE index | `TABLE ACCESS FULL` | 10,332 | 50 | 228.21 |
| `user_id = 99999` AFTER `IDX_BENCH_USER_ID` | `INDEX RANGE SCAN` + `ROWID BATCHED` | 579 | 50 | **3.71** |
| `user_id = 1` (30% hot user), optimizer's choice | `TABLE ACCESS FULL` | 10,335 | 1,500,000 | 1,036.62 |
| `user_id = 1`, index forced | `INDEX RANGE SCAN` + `ROWID BATCHED` | ~959,000 | 1,500,000 | 809.86 |
| Unbounded (all rows) | `INDEX FULL SCAN` + `ROWID` | 52,953 | 5,000,000 | 3,632.85 |
| `OFFSET 2000000 FETCH 20` | `WINDOW NOSORT STOPKEY` | 21,184 | 20 | 805.91 |
| **Keyset** `(created_at, id)` | `COUNT STOPKEY` + `INDEX RANGE SCAN` | 4 | 20 | **8.66** |

- **Selective query:** the index cut average time from 228.21 ms to 3.71 ms (**~60x**) and optimizer cost from 10,332 to 579 (**~18x**).
- **Hot user (30% of rows):** the optimizer chose a full scan and rated the forced index plan about 93x costlier, but the forced index plan ran faster in every recorded run (809.86 ms vs 1,036.62 ms average). The cost model and the measured time disagree here; the cause has not been verified.
- **Deep pagination:** keyset pagination is **~93x faster** than `OFFSET 2000000` (8.66 ms vs 805.91 ms).