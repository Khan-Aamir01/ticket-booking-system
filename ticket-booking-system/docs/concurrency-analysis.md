# Concurrency Analysis

High-contention ticket booking creates classic race conditions: two or more users selecting overlapping seats simultaneously, multi-seat partial holds, database deadlocks, hold-expiry vs. payment-confirmation races, and duplicate payment callbacks.

`ReservationService` abstracts seat acquisition behind `SeatReservationStrategy` (configured via `reservation.strategy`), implementing three selectable concurrency strategies (**A, B, and C**).

---

## 1. Strategy Implementations (A, B, C)

### Strategy A: JVM Reentrant Lock (`JVM_REENTRANT_LOCK` -> `JvmLockSeatReservationStrategy`)
- **Mechanism:** Acquires an in-memory per-show `ReentrantLock` in the application JVM before validating `show_seats` rows, updating statuses to `HELD`, and inserting `Reservation` / `ReservationSeat`.
- **Weakness:** Works only for a **single JVM instance**. In a multi-node cluster (`N >= 2` app replicas behind a load balancer), two JVMs hold separate lock maps and can simultaneously read `status = 'AVAILABLE'` before either commits, causing double-booking or late optimistic lock failures. Furthermore, serializing on show ID blocks non-overlapping seats (e.g., Seat `A1` waits behind Seat `Z20` in the same show).

### Strategy B: Pessimistic Database Row Lock (`PESSIMISTIC_WRITE` -> `PessimisticLockSeatReservationStrategy`)
- **Mechanism:** Sorts requested `showSeatIds` in canonical **ascending ID order** and issues `SELECT ... FOR UPDATE` (`LockModeType.PESSIMISTIC_WRITE`), holding Oracle TX mode-6 exclusive row locks while checking eligibility, inserting `reservations`, and updating `show_seats`.
- **Deadlock Prevention:** Unsorted lock acquisition (`Thread 1: A10 -> A11`, `Thread 2: A11 -> A10`) triggers Oracle `ORA-00060: deadlock detected while waiting for resource`. Canonical ascending ID sorting enforces a Directed Acyclic Wait Graph, making cyclic waits impossible.
- **Cost under Contention:** Requires **multiple round trips** (`SELECT ... FOR UPDATE` + `UPDATE` + `INSERT`) and forces contending threads to hold Hikari connections and block inside Oracle (`enq: TX - row lock contention`) across the read-check-write window.

### Strategy C: Atomic Conditional `UPDATE` (`CONDITIONAL_UPDATE` -> `ConditionalUpdateSeatReservationStrategy`, **Default**)
- **Mechanism:** Eliminates explicit `SELECT ... FOR UPDATE` read locks. Sorts `showSeatIds`, creates the `Reservation`, and executes a single atomic conditional SQL `UPDATE` checking eligibility inside the `WHERE` predicate:
  ```sql
  UPDATE show_seats
  SET status = 'HELD',
      reservation_id = :reservationId,
      hold_expires_at = :holdExpiresAt,
      version = version + 1,
      updated_at = :now
  WHERE show_id = :showId
    AND id IN (:sortedSeatIds)
    AND (
         status = 'AVAILABLE'
      OR ((status = 'HELD' OR status = 'LOCKED')
          AND hold_expires_at IS NOT NULL
          AND hold_expires_at < :now)
    );
  ```
- **All-or-Nothing Atomicity:** The service checks `updatedRows == sortedSeatIds.size()`. If even 1 seat in a multi-seat selection was already `HELD` or `BOOKED`, `updatedRows < requestedCount`, triggering `SeatUnavailableException` -> full `@Transactional` rollback (zero partial holds).
- **Why No Explicit Read Lock Is Needed:** Oracle acquires an implicit exclusive row lock per candidate row as it evaluates the `WHERE` clause. When two transactions race on Seat `101`, Tx2 briefly waits for Tx1's commit, re-evaluates `WHERE status = 'AVAILABLE'` against Tx1's newly committed `HELD` state, matches `0` rows, and immediately fails fast. Read-only `SELECT` seat map queries remain non-blocking via Oracle MVCC.

---

## 2. Measured Results & Comparison Matrix

### 2.1 Measured Concurrency Correctness (`SeatReservationConcurrencyIntegrationTest`, Task 17)
Verified against a live Oracle container (`ExecutorService` + `CountDownLatch` start-gate barrier). Scenarios 1 and 2 submit 100 customer tasks to a 30-thread pool, scenario 3 submits 50 customer tasks to a 25-thread pool, and scenarios 4 and 5 use 2 threads, so at most 30 customers (25 in scenario 3) are in flight simultaneously:

| Scenario | Strategy A (`JVM_REENTRANT_LOCK`) | Strategy B (`PESSIMISTIC_WRITE`) | Strategy C (`CONDITIONAL_UPDATE`) | Verified DB Invariant |
| :--- | :--- | :--- | :--- | :--- |
| **1 Seat / 100 Requests (30-thread pool)** | `1` success, `99` conflicts | `1` success, `99` conflicts | `1` success, `99` conflicts | `COUNT(*) = 1` in `reservation_seats` |
| **5 Seats / 100 Requests (30-thread pool)** | `5` successes, `95` conflicts | `5` successes, `95` conflicts | `5` successes, `95` conflicts | `COUNT(DISTINCT show_seat_id) = 5` |
| **10 Seats / 50 Overlapping Pairs (25-thread pool)** | `<= 5` wins, `0` partial holds | `<= 5` wins, `0` partial holds | `<= 5` wins, `0` partial holds | `GROUP BY show_seat_id HAVING COUNT(*) > 1` -> `0` rows |
| **Deadlock Prevention (2 threads)** | Single-show mutex | Ascending `showSeatId` sort prevents `ORA-00060` | Single-statement sorted `UPDATE` | `0` deadlocks with sorted IDs (`ORA-00060` confirmed when unsorted) |

### 2.2 Measured Strategy C Under Load (Task 31 Baseline & Task 32 Hikari Sweep)
Environment: one local PC (6-core CPU, 8 GB RAM) running Docker (Oracle AI Database 26ai Free) and Spring Boot (`CONDITIONAL_UPDATE` active, `5,000` seeded `show_seats`).

#### End-to-End 6-Step Funnel Baseline (`hikari.maximum-pool-size=10`, Measured `2026-12-04`)
*(Workload: `GET /api/movies` -> `GET /api/shows` -> `GET /api/shows/{id}/seats` -> `POST /api/reservations` -> `POST /api/bookings` -> `POST /api/payments/initiate`.)*

| Profile | Samples | Throughput (RPS) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | 409 Conflicts (Expected) | 5xx / Net Errors |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **10 users (`60s`)** | 3,481 | 58.28 | 162.1 | 82 | 599 | 745 | 1 (0.03%) | 0 (0.00%) |
| **50 users (`60s`)** | 3,804 | 63.60 | 724.5 | 741 | 1,316 | 1,603 | 13 (0.34%) | 0 (0.00%) |
| **100 users (`60s`)** | 3,963 | 66.17 | 1,338.5 | 1,239 | 2,546 | 2,954 | 40 (1.01%) | 0 (0.00%) |
| **250 users (`60s`)** | 4,025 | 67.16 | 3,203.7 | 2,833 | 6,277 | 7,319 | 66 (1.64%) | 0 (0.00%) |
| **500 users (`60s`)** | 3,879 | 64.67 | 6,196.8 | 5,965 | 11,861 | 14,676 | 103 (2.66%) | 13 (0.34%) |
| **Spike 10 -> 500 (`120s`)** | 6,478 | 54.12 | 2,495.2 | 138 | 14,753 | 15,014 | 10 (0.15%) | 300 (4.63%) |

#### Reservation Endpoint (`POST /api/reservations`) Breakdown from Same Runs
| Concurrent Users | Total | `201 Created` | Expected `409 Conflict` | Avg (ms) | p95 (ms) | p99 (ms) | `5xx` Errors |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **10 users** | 577 | 576 | 1 (0.17%) | 69.7 | 122 | 1,204 | 0 |
| **50 users** | 636 | 623 | 13 (2.04%) | 949.5 | 1,456 | 1,823 | 0 |
| **100 users** | 675 | 635 | 40 (5.93%) | 1,950.4 | 2,775 | 3,369 | 0 |
| **250 users** | 684 | 618 | 66 (9.65%) | 4,811.6 | 6,690 | 8,385 | 0 |
| **500 users** | 656 | 544 | 103 (15.70%) | 8,440.7 | 14,578 | 15,005 | 9 |

#### Strategy C Under HikariCP Pool Size Sweep (`100` concurrent threads, `60s`)
| Pool Size | Throughput (RPS) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg Pool Acquire (ms) | Oracle DB CPU (s) | 409 Conflicts | 5xx Errors |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 5 | 52.2 | 1,781.3 | 1,495 | 3,598 | 3,983 | 853.13 | 54.94 | 24 | 0 |
| **10** | **61.6** | **1,497.0** | **1,328** | **3,051** | 4,036 | 677.98 | 83.03 | 26 | 0 |
| 20 | 52.4 | 1,773.1 | 1,697 | 3,376 | 4,422 | 708.80 | 97.54 | 21 | 0 |
| 50 | 36.0 | 2,604.7 | 2,054 | 6,688 | 8,081 | 644.72 | 97.40 | 15 | 0 |

- Throughput plateaus around 58–67 req/s across 10–500 users while latency grows from 162.1 ms to 6,196.8 ms, and pool size **10** outperformed **50** (`61.6 RPS` / `3,051 ms p95` vs `36.0 RPS` / `6,688 ms p95`, a 42% throughput drop). `Avg Pool Acquire` stayed `645–853 ms` across all pool sizes, showing the bottleneck sits behind the pool (database/machine) rather than pool starvation.
- *(Direct side-by-side JMeter throughput comparison between Strategy A, B, and C under identical `100`-user load has not yet been executed: run JMeter with `--reservation.strategy=JVM_REENTRANT_LOCK`, `PESSIMISTIC_WRITE`, and `CONDITIONAL_UPDATE` to populate `<MEASURE>` values below.)*

| Evaluation Dimension | Strategy A: JVM Lock | Strategy B: Pessimistic Lock | Strategy C: Atomic Conditional UPDATE |
| :--- | :--- | :--- | :--- |
| **Multi-Node Cluster Safety** | **Unsafe** (single JVM only) | **Safe** (DB-enforced) | **Safe** (DB-enforced) |
| **Lock Granularity** | Coarse (entire `showId`) | Fine (`show_seat_id` row) | Fine (`show_seat_id` row, write-only) |
| **Round Trips per Attempt** | `SELECT` + `UPDATE`s + `INSERT` | `SELECT FOR UPDATE` + `UPDATE`s + `INSERT` | `INSERT reservation` + **1 `UPDATE`** + `INSERT seats` |
| **Throughput (`100` JMeter threads, pool 10)** | `<MEASURE>` | `<MEASURE>` | `66.17 RPS` baseline (`61.6 RPS` in Hikari pool sweep) |
| **Overall / Reservation `p95` (`100` threads)** | `<MEASURE>` | `<MEASURE>` | `2,546 ms` overall / `2,775 ms` reservation (`3,051 ms` in pool sweep) |

---

## 3. Secondary Concurrency Races Addressed Beyond Seat Selection

1. **Hold Expiry (`ExpiryService`) vs. Payment Settlement (`PaymentService`):**
   - `PaymentService.settleSuccessfulPaymentConditionallyTx` enforces conditional `UPDATE reservations SET status='CONFIRMED' WHERE id=:resId AND status='HELD' AND expires_at >= :now` and conditional `UPDATE show_seats SET status='BOOKED'`.
   - `ExpiryService` executes per-reservation `REQUIRES_NEW` conditional transitions (`HELD -> EXPIRED`), while `StateTransitionEnforcer` forbids `EXPIRED -> CONFIRMED` and `CONFIRMED -> EXPIRED`. If a gateway `SUCCESS` arrives after expiry or seat reassignment, settlement rolls back and `executeCompensationOutsideLongTx` refunds the payment outside any DB transaction.
2. **Duplicate Payment Webhooks:**
   - `PaymentController.handleCallback` -> `PaymentService.applyCallbackTx` / `settleSuccessfulPaymentConditionallyTx` uses conditional updates + `PaymentRepository` `PESSIMISTIC_WRITE` serialization and returns idempotent `duplicateCallbackIgnored=true` (`PAYMENT_DUPLICATE_CALLBACK`) without double-confirming bookings or emitting duplicate outbox events.
3. **Outbox Worker Horizontal Scaling:**
   - `OutboxPublisherService` claims rows using Oracle `FOR UPDATE SKIP LOCKED` (`OutboxEventRepository.claimUnpublishedBatchSkipLocked`), allowing multiple app instances to publish disjoint batches without blocking or double-claiming the same row.
4. **Kafka Consumer At-Least-Once Redelivery:**
   - `NotificationProcessingService` inserts into `processed_events` (`UNIQUE (event_id)`) and calls `saveAndFlush` before invoking `NotificationSender` and committing Kafka offsets manually, ensuring duplicate deliveries never send duplicate user notifications.
