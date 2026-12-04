# Database Design

The schema is managed declaratively via **25 Flyway migrations** (`V1__init_schema.sql` through `V25__add_bookings_keyset_index.sql`) targeting **Oracle Database 23c Free**. All timestamps are normalized to UTC (`TIMESTAMP(6)` with `SYS_EXTRACT_UTC(SYSTIMESTAMP)` defaults and JVM/JDBC session time zone `UTC`).

---

## 1. Entity-Relationship Diagram

```mermaid
erDiagram
    USERS ||--o{ REFRESH_TOKENS : owns
    USERS ||--o{ THEATRES : manages
    USERS ||--o{ RESERVATIONS : places
    USERS ||--o{ BOOKINGS : owns
    USERS ||--o{ PAYMENTS : initiates

    THEATRES ||--o{ SCREENS : contains
    SCREENS ||--o{ SEATS : defines
    SCREENS ||--o{ SHOWS : hosts
    MOVIES ||--o{ SHOWS : screened_in

    SHOWS ||--o{ SHOW_SEATS : allocates
    SEATS ||--o{ SHOW_SEATS : instantiated_as
    SHOWS ||--o{ RESERVATIONS : targets
    SHOWS ||--o{ BOOKINGS : booked_for

    RESERVATIONS ||--o{ SHOW_SEATS : holds_via_fk
    RESERVATIONS ||--o{ RESERVATION_SEATS : contains
    SHOW_SEATS ||--o{ RESERVATION_SEATS : mapped_to

    RESERVATIONS ||--o| BOOKINGS : converts_to
    RESERVATIONS ||--o{ PAYMENTS : attempted_for

    BOOKINGS ||--o{ PAYMENTS : settles
    BOOKINGS ||--o{ BOOKING_EVENTS : audits
    BOOKINGS ||--o{ PAYMENT_REFUNDS : refunded_for

    PAYMENTS ||--o{ PAYMENT_EVENTS : audits
    PAYMENTS ||--o{ PAYMENT_REFUNDS : compensated_by

    OUTBOX_EVENTS {
        number id PK
        varchar aggregate_type
        varchar aggregate_id
        varchar event_type
        clob payload
        varchar status
        number retry_count
        timestamp created_at
        timestamp processed_at
        timestamp published_at
        varchar topic
    }

    PROCESSED_EVENTS {
        number id PK
        varchar event_id UK
        varchar consumer_group
        varchar event_type
        varchar aggregate_id
        varchar topic
        number partition_id
        number record_offset
        timestamp processed_at
    }
```

*(Flyway also creates `schema_version_check` in `V1__init_schema.sql` as a baseline marker table.)*

---

## 2. Core Tables, Constraints & Domain Invariants

| Table (Migration) | Primary / Unique Keys | Foreign Keys | Key `CHECK` Constraints & Concurrency Columns |
| :--- | :--- | :--- | :--- |
| `users` (`V2`) | `pk_users(id)`, `uq_users_email(email)` | — | `chk_users_role` (`CUSTOMER`, `ADMIN`, `THEATRE_MANAGER`), `chk_users_enabled` (`0`, `1`) |
| `refresh_tokens` (`V24`) | `pk_refresh_tokens(id)`, `uq_refresh_tokens_hash(token_hash)` | `fk_refresh_tokens_user` -> `users(id) ON DELETE CASCADE` | Stores SHA-256 hash only; plaintext token is never persisted |
| `movies` (`V3`) | `pk_movies(id)` | — | `chk_movies_duration` (`duration_minutes > 0`), `chk_movies_active` (`0`, `1`) |
| `theatres` (`V4`, `V15`) | `pk_theatres(id)` | `fk_theatres_manager` -> `users(id)` | `chk_theatres_active` (`0`, `1`) |
| `screens` (`V5`) | `pk_screens(id)` | `fk_screens_theatre` -> `theatres(id)` | `chk_screens_seats` (`> 0`), `chk_screens_type` (`STANDARD`, `IMAX`, `DOLBY`, `4DX`) |
| `seats` (`V6`, `V15`) | `pk_seats(id)`, `uq_seats_screen_number(screen_id, seat_number)` | `fk_seats_screen` -> `screens(id)` | `chk_seats_type` (`STANDARD`, `REGULAR`, `PREMIUM`, `VIP`, `RECLINER`, `WHEELCHAIR`) |
| `shows` (`V7`) | `pk_shows(id)` | `fk_shows_movie` -> `movies(id)`, `fk_shows_screen` -> `screens(id)` | `chk_shows_status` (`SCHEDULED`, `CANCELLED`, `COMPLETED`), `chk_shows_end_after_start`, `version` |
| `show_seats` (`V8`, `V16`, `V17`) | `pk_show_seats(id)`, `uq_show_seats_show_seat(show_id, seat_id)` | `fk_show_seats_show` -> `shows(id)`, `fk_show_seats_seat` -> `seats(id)`, `fk_show_seats_reservation` -> `reservations(id)` | `chk_show_seats_status` (`AVAILABLE`, `LOCKED`, `HELD`, `BOOKED`), `chk_show_seats_price` (`>= 0`), `hold_expires_at`, `version` |
| `reservations` (`V9`, `V17`, `V18`) | `pk_reservations(id)`, `uq_reservations_token(reservation_token)`, `uq_reservations_user_idempotency(user_id, idempotency_key)` | `fk_reservations_user` -> `users(id)`, `fk_reservations_show` -> `shows(id)` | `chk_reservations_status` (`HELD`, `CONFIRMED`, `EXPIRED`, `CANCELLED`, `PENDING`), `chk_reservations_amount` (`>= 0`), `expires_at`, `version` |
| `reservation_seats` (`V10`) | `pk_reservation_seats(id)`, `uq_res_seats_res_seat(reservation_id, show_seat_id)` | `fk_res_seats_reservation` -> `reservations(id)`, `fk_res_seats_show_seat` -> `show_seats(id)` | `chk_res_seats_price` (`>= 0`) |
| `bookings` (`V11`, `V19`) | `pk_bookings(id)`, `uq_bookings_reference(booking_reference)`, `uq_bookings_idempotency_key(idempotency_key)`, `uq_bookings_reservation(reservation_id)` | `fk_bookings_user` -> `users(id)`, `fk_bookings_show` -> `shows(id)`, `fk_bookings_reservation` -> `reservations(id)` | `chk_bookings_status` (`PENDING_PAYMENT`, `CONFIRMED`, `FAILED`, `EXPIRED`, `CANCELLED`, `REFUNDED`), `version` |
| `booking_events` (`V13`, `V19`) | `pk_booking_events(id)` | `fk_booking_events_booking` -> `bookings(id)` | Append-only audit trail (`BOOKING_CREATED`, `BOOKING_CONFIRMED`, `BOOKING_FAILED`, `BOOKING_EXPIRED`, `BOOKING_CANCELLED`, `SEATS_CONFIRMED`, `PAYMENT_ATTACHED`, `TICKET_GENERATED`, `BOOKING_REFUNDED`) |
| `payments` (`V12`, `V20`, `V21`) | `pk_payments(id)`, `uq_payments_txn_ref(transaction_reference)`, `uq_payments_idempotency(idempotency_key)` | `fk_payments_reservation` -> `reservations(id)`, `fk_payments_booking` -> `bookings(id)`, `fk_payments_user` -> `users(id)` | `chk_payments_status` (`INITIATED`, `PENDING`, `SUCCESS`, `FAILED`, `REFUND_REQUIRED`, `REFUNDED`), `chk_payments_method`, `attempt_number`, `version` |
| `payment_events` (`V20`, `V21`) | `pk_payment_events(id)` | `fk_payment_events_payment` -> `payments(id)` | Immutable audit events (`PAYMENT_INITIATED`..`PAYMENT_RECONCILED`) |
| `payment_refunds` (`V21`) | `pk_payment_refunds(id)`, `uq_payment_refunds_ref(refund_reference)` | `fk_payment_refunds_payment` -> `payments(id)`, `fk_payment_refunds_booking` -> `bookings(id)` | `chk_payment_refunds_status` (`PENDING`, `COMPLETED`, `FAILED`), `chk_payment_refunds_amount` (`>= 0`) |
| `outbox_events` (`V14`, `V22`) | `pk_outbox_events(id)` | — | `chk_outbox_status` (`PENDING`, `PROCESSED`, `FAILED`), `published_at`, `topic`, `retry_count` |
| `processed_events` (`V23`) | `pk_processed_events(id)`, `uq_processed_events_event_id(event_id)` | — | `UNIQUE (event_id)` prevents concurrent duplicate consumer side effects |

### Key Structural Safety Guarantees
- **One Booking per Reservation (`uq_bookings_reservation`):** Even if two HTTP threads try to convert the same `reservation_id` into a booking concurrently, Oracle's unique constraint guarantees at most one row exists.
- **User-Scoped Reservation Idempotency (`uq_reservations_user_idempotency`):** Upgraded in `V18` from global `idempotency_key` uniqueness to `(user_id, idempotency_key)` so one user's retry key cannot collide with or leak another user's reservation.
- **Seat Inventory Uniqueness (`uq_show_seats_show_seat`):** Guarantees exactly one inventory state row per `(show_id, seat_id)`.

---

## 3. Index Rationale & Query Plan Evidence

Oracle does **not** automatically index foreign key columns; every foreign key in this schema has an explicit B-Tree index to prevent parent-table TM lock contention and avoid full table scans on joins.

| Index | Table (Columns) | Rationale & Access Pattern |
| :--- | :--- | :--- |
| `idx_screens_theatre_id`, `idx_theatres_manager_id` | `screens(theatre_id)`, `theatres(manager_id)` | Venue hierarchy queries + RBAC manager checks |
| `idx_seats_screen_id`, `idx_seats_screen_type` | `seats(screen_id)`, `seats(screen_id, seat_type)` | Screen layout hydration & tier pricing generation |
| `idx_shows_movie_id`, `idx_shows_screen_id`, `idx_shows_show_time`, `idx_shows_status_time` | `shows(...)` | Discovery filtering (`status = 'SCHEDULED' AND show_time >= ...`), screen overlap checks |
| `idx_show_seats_show_id`, `idx_show_seats_seat_id`, `idx_show_seats_show_status` | `show_seats(...)` | Seat map display (`GET /api/shows/{id}/seats`) and Strategy C predicate narrowing (`show_id, status`) |
| `idx_show_seats_held_expires`, `idx_show_seats_reservation_id` | `show_seats(status, hold_expires_at)`, `show_seats(reservation_id)` | Fast release of expired holds and direct `reservation_id -> show_seats` updates on confirm/cancel |
| `idx_reservations_status_expires` | `reservations(status, expires_at)` | `ExpiryService` sweep finding `HELD` holds past `expires_at` without scanning historical rows |
| `idx_reservations_user_id`, `idx_reservations_show_id` | `reservations(...)` | User/show reservation lookups + FK indexing |
| `idx_res_seats_reservation_id`, `idx_res_seats_show_seat_id` | `reservation_seats(...)` | Join hydration and reverse lookup |
| `idx_bookings_user_id`, `idx_bookings_show_id`, `idx_bookings_status_time` | `bookings(...)` | User/show lookups and operational reporting |
| `idx_bookings_created_id`, `idx_bookings_user_created_id` (`V25`) | `bookings(created_at, id)`, `bookings(user_id, created_at, id)` | **Keyset pagination index** avoiding `O(offset)` scans and in-memory `SORT ORDER BY` |
| `idx_payments_reservation_id`, `idx_payments_booking_id`, `idx_payments_status`, `idx_payments_user_id`, `idx_payments_booking_attempt` | `payments(...)` | Attempt ordering, reconciliation sweeps (`PENDING` past timeout), and booking ledger joins |
| `idx_payment_refunds_payment_id`, `idx_payment_refunds_booking_id`, `idx_payment_refunds_status` | `payment_refunds(...)` | Refund audit joins and failed-refund recovery |
| `idx_booking_events_booking_id`, `idx_booking_events_type_time`, `idx_payment_events_payment_id`, `idx_payment_events_type_time` | `booking_events`, `payment_events` | Audit timeline queries |
| `idx_outbox_status_created`, `idx_outbox_unpublished` (`V22`), `idx_outbox_aggregate` | `outbox_events(...)` | `OutboxPublisherService` FIFO scan on `(published_at, status, created_at)` where `published_at IS NULL` |
| `idx_processed_events_aggregate`, `uq_processed_events_event_id` | `processed_events(...)` | Kafka deduplication (`O(log N)` unique probe) |
| `idx_refresh_tokens_user` | `refresh_tokens(user_id, revoked_at)` | Logout/rotation token revocation per user |

### Selectivity & When Indexes Do Not Help (Task 29 Findings)
- **High Selectivity (`user_id = 99999`, `~0.018%` estimated / `50` actual out of 5M rows):** Adding a B-Tree index changed the Oracle plan from `TABLE ACCESS FULL` (Cost `10,332`) to `INDEX RANGE SCAN` + `TABLE ACCESS BY INDEX ROWID BATCHED` (Cost `573`).
- **Low Selectivity / Skew (`30%` of rows):** When a hot user owns `30%` of the table, Oracle's cost-based optimizer intentionally ignores the index and picks `TABLE ACCESS FULL`, because chasing `1.5M` scattered single-block `ROWID` lookups costs far more I/O than sequential multiblock reads.
- **Deep Pagination:** `OFFSET N FETCH NEXT 20` still scans/discards `N` rows (`O(N)` work), whereas composite index `(created_at, id)` / `(user_id, created_at, id)` with a keyset predicate `(created_at > :cursorTs OR (created_at = :cursorTs AND id > :cursorId))` seeks directly in `O(log N)` time.
