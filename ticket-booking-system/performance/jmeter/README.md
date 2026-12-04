# JMeter Performance & Contention Test Suite (Task 31)

Non-GUI Apache JMeter test plans and deterministic Oracle reset/seed automation for the Ticket Booking System.

## Covered Endpoints
1. `GET /api/movies?page=0&size=10`
2. `GET /api/shows` (extracts random `SHOW_ID`)
3. `GET /api/shows/{id}/seats` (selects from `AVAILABLE` seats or falls back to contended seat)
4. `POST /api/reservations` (`Authorization: Bearer ${token}`, unique `idempotencyKey: ${__UUID()}`)
5. `POST /api/bookings` (executed when reservation succeeds `201`, unique `idempotencyKey: ${__UUID()}`)
6. `POST /api/payments/initiate` (executed when booking succeeds `201`, unique `idempotencyKey: ${__UUID()}`)

## Directory Structure
- `ticket-booking-load.jmx` — Parameterized sustained load test (`10`, `50`, `100`, `250`, `500` users)
- `ticket-booking-spike.jmx` — `10 -> 500` spike profile (`10` baseline users for `120s`, `+490` burst users at `t=30..60s`)
- `scripts/reset_and_seed.sql` — Cleans Oracle transactional tables and seeds 500 customers, 1 movie, 1 theatre, 1 screen (1,000 seats), and 5 shows (5,000 `AVAILABLE` `show_seats`)
- `scripts/seed-and-reset.ps1` — Runs `reset_and_seed.sql` and generates `data/users_tokens.csv` (`userId,email,token`) with valid HS256 JWTs signed via `JWT_SECRET`
- `scripts/run-all-profiles.ps1` — Resets DB before every run and executes all 6 profiles in non-GUI (`-n`) mode, saving CSV results under `results/`
- `scripts/analyze-results.ps1` — Summarizes per-endpoint `2xx`, **`409` Expected Seat Conflicts**, unexpected `4xx`, **`5xx` Server Errors**, latency percentiles (`p50`, `p95`, `p99`), and throughput (`RPS`)

## Usage (Non-GUI)

1. Ensure Oracle (`ticket_booking_oracle`), Kafka (`ticket_booking_kafka`), and the Spring Boot app (`localhost:8080`) are running.
2. Reset & seed Oracle + generate `data/users_tokens.csv`:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\performance\jmeter\scripts\seed-and-reset.ps1
   ```
3. Run a single profile (example: `100` users for `60s`):
   ```powershell
   cd performance\jmeter
   jmeter -n -t ticket-booking-load.jmx -Jthreads=100 -Jrampup=15 -Jduration=60 -l results\run_100_users.csv
   powershell -ExecutionPolicy Bypass -File .\scripts\analyze-results.ps1 -CsvFiles results\run_100_users.csv
   ```
4. Run **all 6 profiles** (`10`, `50`, `100`, `250`, `500`, and `10 -> 500` spike) with automatic pre-run resets:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\performance\jmeter\scripts\run-all-profiles.ps1
   ```

## HTTP 409 Conflict vs. 5xx Reporting
- Under concurrent seat contention (`POST /api/reservations`), `HTTP 409 Conflict` is the **expected business invariant** (atomic conditional update / pessimistic lock rejection preventing double-booking).
- JMeter JSR223 post-processors keep `prev.setSuccessful(true)` on `409` while tagging `responseMessage = CONFLICT_409_EXPECTED` and keeping `responseCode = 409`, so:
  - Downstream `POST /api/bookings` and `POST /api/payments/initiate` are skipped for `409` threads (`RESERVATION_ACQUIRED = false`).
  - `analyze-results.ps1` reports `Conflict409_Exp` completely separately from `Other4xx` and `Errors5xx_Net`.

## HikariCP Pool Size & Lock Audit (Task 32)
Run the automated HikariCP pool sweep (`5, 10, 20, 50` connections under identical 100-thread JMeter load for 60s):
```powershell
powershell -ExecutionPolicy Bypass -File .\performance\jmeter\scripts\run-hikari-experiment.ps1
```
Each run resets Oracle via `seed-and-reset.ps1`, starts the packaged JAR with `--spring.datasource.hikari.maximum-pool-size=<N>`, polls Actuator (`hikaricp.connections.active`, `idle`, `pending`, `acquire`) + Docker CPU + Oracle `V$SYS_TIME_MODEL` (`DB CPU`) + `inspect_oracle_locks.sql` (`V$TRANSACTION`, `V$LOCK`), and appends metrics to `performance/jmeter/results/hikari_pool_comparison.csv`.

To run live Oracle transaction/lock inspection standalone against container `ticket_booking_oracle`:
```powershell
Get-Content .\performance\jmeter\scripts\inspect_oracle_locks.sql -Raw | docker exec -i ticket_booking_oracle sqlplus -s ticket_user/ticket_pass@//localhost:1521/FREEPDB1
```
