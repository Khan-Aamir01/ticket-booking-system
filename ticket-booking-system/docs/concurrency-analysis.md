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
Verified against a live Oracle 23c Free container (`ExecutorService` + `CountDownLatch` start-gate barrier):

| Scenario | Strategy A (`JVM_REENTRANT_LOCK`) | Strategy B (`PESSIMISTIC_WRITE`) | Strategy C (`CONDITIONAL_UPDATE`) | Verified DB Invariant |
| :--- | :--- | :--- | :--- | :--- |
| **1 Seat / 100 Threads** | `1` success, `99` conflicts | `1` success, `99` conflicts | `1` success, `99` conflicts | `COUNT(*) = 1` in `reservation_seats` |
| **5 Seats / 100 Threads** | `5` successes, `95` conflicts | `5` successes, `95` conflicts | `5` successes, `95` conflicts | `COUNT(DISTINCT show_seat_id) = 5` |
| **10 Seats / 50 Overlapping Pairs** | `<= 5` wins, `0` partial holds | `<= 5` wins, `0` partial holds | `<= 5` wins, `0` partial holds | `GROUP BY show_seat_id HAVING COUNT(*) > 1` -> `0` rows |
| **Deadlock Prevention** | Single-show mutex | Ascending `showSeatId` sort prevents `ORA-00060` | Single-statement sorted `UPDATE` | `0` deadlocks with sorted IDs (`ORA-00060` confirmed when unsorted) |

### 2.2 Measured Strategy C Under Load (Task 31 Baseline JMeter Sweep)
With Strategy C (`CONDITIONAL_UPDATE`) active across increasing concurrent user profiles (`reset_and_seed.sql`, `5,000` show seats):

| Concurrent Users | `POST /api/reservations` Total | `201 Created` | Expected `409 Conflict` | Avg (ms) | p95 (ms) | p99 (ms) | `5xx` Errors |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **10 users** | 577 | 576 | 1 (0.17%) | 69.7 | 122 | 1,204 | 0 |
| **50 users** | 636 | 623 | 13 (2.04%) | 949.5 | 1,456 | 1,823 | 0 |
| **100 users** | 675 | 635 | 40 (5.93%) | 1,950.4 | 2,775 | 3,369 | 0 |
| **250 users** | 684 | 618 | 66 (9.65%) | 4,811.6 | 6,690 | 8,385 | 0 |
| **500 users** | 656 | 544 | 103 (15.70%) | 8,440.7 | 14,578 | 15,005 | 9 |

*(Direct side-by-side JMeter throughput comparison between Strategy A, B, and C under identical `100`-user load has not yet been executed: run JMeter with `--reservation.strategy=JVM_REENTRANT_LOCK`, `PESSIMISTIC_WRITE`, and `CONDITIONAL_UPDATE` to populate `<MEASURE>` values below.)*

| Evaluation Dimension | Strategy A: JVM Lock | Strategy B: Pessimistic Lock | Strategy C: Atomic Conditional UPDATE |
| :--- | :--- | :--- | :--- |
| **Multi-Node Cluster Safety** | **Unsafe** (single JVM only) | **Safe** (DB-enforced) | **Safe** (DB-enforced) |
| **Lock Granularity** | Coarse (entire `showId`) | Fine (`show_seat_id` row) | Fine (`show_seat_id` row, write-only) |
| **Round Trips per Attempt** | `SELECT` + `UPDATE`s + `INSERT` | `SELECT FOR UPDATE` + `UPDATE`s + `INSERT` | `INSERT reservation` + **1 `UPDATE`** + `INSERT seats` |
| **Throughput (`100` JMeter threads)** | `<MEASURE>` | `<MEASURE>` | `66.17 RPS` (overall flow baseline, `run_100_users.csv`) |
| **Reservation `p95` (`100` JMeter threads)** | `<MEASURE>` | `<MEASURE>` | `2,775 ms` (baseline default pool `10`) |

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
