# Ticket Booking & Reservation Engine

A high-concurrency **Modular Monolith** ticket booking backend built with **Java 21**, **Spring Boot 3.3.5**, **Oracle Database 23c Free**, **Flyway**, **Apache Kafka (KRaft)**, and **Micrometer / Actuator**. Engineered around zero double-booking guarantees, strict transaction boundaries outside external payment I/O, transactional outbox delivery, and SQL/JVM performance observability.

---

## Architecture Overview

- **Layered Modular Monolith:** Requests flow through `CorrelationIdFilter` (MDC tracing) -> `LoginRateLimitFilter` -> `JwtAuthenticationFilter` (`SecurityConfig` stateless RBAC) -> REST controllers (`ApiResponse<T>` / `ApiError`) -> service & strategy orchestrators (`StateTransitionEnforcer`, `open-in-view: false`) -> Spring Data JPA / HikariCP -> Oracle 23c (`V1`–`V25` Flyway migrations).
- **Concurrency Engine (`SeatReservationStrategy`):** Supports pluggable `JVM_REENTRANT_LOCK` (Strategy A), `PESSIMISTIC_WRITE` with ascending ID sorting (Strategy B), and default **Atomic Conditional `UPDATE`** (`CONDITIONAL_UPDATE`, Strategy C) for single-statement all-or-nothing seat holds.
- **Payment Isolation & Compensation:** `PaymentService` splits each attempt into a short Phase 1 DB Tx (`INITIATED`), external `PaymentGateway` I/O strictly outside any DB transaction (`TransactionSynchronizationManager.isActualTransactionActive() == false`), and a short Phase 3 conditional settlement Tx—automatically rolling back and issuing an outside-Tx refund (`REFUND_REQUIRED` -> `PaymentRefund` -> `REFUNDED`) if a hold expires or seats are reassigned before settlement.
- **Transactional Outbox & Idempotent Kafka Consumer:** Domain transactions persist events atomically to `outbox_events`. `OutboxPublisherService` claims pending rows via Oracle `FOR UPDATE SKIP LOCKED`, waits for Kafka broker ACK, and stamps `published_at`. `NotificationConsumer` deduplicates against `processed_events` (`UNIQUE (event_id)`) before manual offset acknowledgment.

### Detailed Documentation
- [System Architecture & Sequence Diagrams](docs/architecture.md)
- [Database Design, ER Diagram & Index Rationale](docs/database-design.md)
- [REST API Reference](docs/api-documentation.md)
- [Concurrency Analysis (Strategies A, B, C)](docs/concurrency-analysis.md)
- [Performance Report & Reproduction Runbook](performance/PERFORMANCE_REPORT.md)

---

## Setup Instructions

### Prerequisites
- **Java 21** (Maven Wrapper `mvnw.cmd` / `./mvnw` included)
- **Docker Desktop** (for Oracle 23c Free and Apache Kafka KRaft)
- **Apache JMeter 5.6+** on `PATH` (for load tests)

### 1. Start Infrastructure (`docker compose up`)
Run from the **workspace root** (`Ticket Booking System/`, whose `docker-compose.yml` starts both `ticket_booking_oracle` and `ticket_booking_kafka`):
```powershell
cd "c:\Users\aamir\OneDrive\Desktop\Aamir\Ticket Booking System"
docker compose up -d
docker compose ps
```
*(Wait until both `ticket_booking_oracle` and `ticket_booking_kafka` report `healthy`.)*

### 2. Run the Application
Run from `ticket-booking-system/` (defaults to Spring profile `dev` on port `8080`, automatically applying Flyway migrations `V1`–`V25`):
```powershell
cd "c:\Users\aamir\OneDrive\Desktop\Aamir\Ticket Booking System\ticket-booking-system"
.\mvnw.cmd spring-boot:run
```
Verify health:
```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
```

### 2b. Run the React Client (Optional UI on `localhost:5173`)
```powershell
cd "c:\Users\aamir\OneDrive\Desktop\Aamir\Ticket Booking System\ticket-booking-system\frontend"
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

- **Post-optimization JMeter comparisons** (Hikari `5/10/20/50` sweep, query/fetch tuning applied to live endpoints, combined stack): `TODO` — run `run-hikari-experiment.ps1` and fill [PERFORMANCE_REPORT.md](performance/PERFORMANCE_REPORT.md).

### 2. Concurrency Invariants (`SeatReservationConcurrencyIntegrationTest`)
- **100 concurrent threads on 1 seat** (Strategies A, B, C): **1 winner, 99 `SeatUnavailableException` conflicts, 0 double bookings** (`COUNT(*) = 1` in `reservation_seats`).
- **100 concurrent threads on 5 seats** (Strategies A, B, C): **5 winners, 95 conflicts, 5 distinct seats held**.
- **50 concurrent threads requesting overlapping 2-seat pairs across 10 seats:** **0 partial holds, 0 duplicate seat assignments** (`HAVING COUNT(*) > 1` -> `0` rows); ascending `show_seat_id` locking eliminated `ORA-00060` deadlocks observed under unsorted locking.

### 3. Hibernate N+1 Fix (`ShowMovieFetchExperimentIntegrationTest`, 100 Shows x 100 Movies)
- **Lazy Loading (N+1):** `140` SQL queries, `373.36 ms`, `6,671 KB` heap delta, `200` managed entities.
- **`JOIN FETCH`:** `1` SQL query, `80.32 ms`, `1,653 KB` heap delta, `200` managed entities.
- **`@EntityGraph`:** `1` SQL query, `64.20 ms`, `2,045 KB` heap delta, `200` managed entities.
- **DTO Projection:** `1` SQL query (**-99.3% SQL queries**), `11.48 ms` (**32.5x faster**), `512 KB` heap delta (**-92.3% memory**), `0` managed entities.

### 4. Oracle 5M-Row Query Plan Comparison (`BookingsQueryPlanAndPaginationExperimentTest`)
- **`user_id = 99999` BEFORE index:** `TABLE ACCESS FULL` on `BOOKINGS_BENCH`, Cost `10,332` (`895` est. rows).
- **`user_id = 99999` AFTER `IDX_BENCH_USER_ID`:** `INDEX RANGE SCAN` + `TABLE ACCESS BY INDEX ROWID BATCHED`, Cost `573` (**~18x cost reduction**, `886` est. rows).
- **Skewed `30%` hot user & deep `OFFSET 2,000,000` vs. Keyset pagination timings:** `TODO` (re-run `BookingsQueryPlanAndPaginationExperimentTest` to record final runtime numbers).

---

## Resume Bullets (`Action + Technique + Measured Result`)

1. **Eliminated seat double-booking and deadlocks under peak contention** by implementing an atomic conditional `UPDATE` reservation strategy (`ConditionalUpdateSeatReservationStrategy`) with canonical ascending seat-ID ordering and Flyway-enforced uniqueness, sustaining **100 concurrent threads on 1 contested seat with exactly 1 reservation and 99 clean conflicts (0 double bookings)** and **up to 250 sustained JMeter users (4,025 requests, 67.16 RPS, 66 expected `409` conflicts) with 0.00% `5xx` errors**.
2. **Resolved Hibernate N+1 query bottlenecks in show catalog reads** by benchmarking lazy loading against `JOIN FETCH`, `@EntityGraph`, and constructor DTO projections across 100 distinct show/movie pairs, cutting SQL round trips from **140 queries to 1**, reducing latency from **373.36 ms to 11.48 ms (32.5x faster)**, and lowering heap allocation delta from **6,671 KB to 512 KB (-92.3%)**.
3. **Improved selective lookup execution plans in a 5M-row skewed Oracle dataset** by designing composite B-Tree indexes (`V25` keyset indexes on `(created_at, id)` / `(user_id, created_at, id)`) and analyzing `EXPLAIN PLAN` / `DBMS_XPLAN` selectivity, reducing query plan cost from **10,332 (`TABLE ACCESS FULL`) to 573 (`INDEX RANGE SCAN`, ~18x reduction)** (`TODO`: add measured deep-pagination latency improvement after re-running `BookingsQueryPlanAndPaginationExperimentTest`).
4. **Decoupled database locks from external payment gateway latency and prevented duplicate notifications** by engineering a 3-phase non-transactional gateway flow with automated late-payment compensation (`REFUND_REQUIRED` -> `PaymentRefund`) alongside a Kafka Transactional Outbox (`FOR UPDATE SKIP LOCKED` + `processed_events` deduplication), keeping DB connection hold time at **`TODO` ms during 250 ms gateway calls** and achieving **`TODO` consumer lag under load**.
5. **Built reproducible non-GUI JMeter performance and HikariCP tuning harnesses** separating expected `409` business conflicts from `5xx` errors across **10–500 concurrent users and 10->500 bursts** (`58.28–67.16 RPS` baseline; **`500`-user `p95` `11,861 ms`, `0.34%` `5xx`**) and automating pool-size sweeps (`5, 10, 20, 50` connections) with Actuator, `V$TRANSACTION`, and DB CPU capture (`TODO`: add tuned pool `p95` latency and DB CPU reduction after executing `run-hikari-experiment.ps1`).
