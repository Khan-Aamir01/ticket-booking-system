# System Architecture

The Ticket Booking System is a **Modular Monolith** built on **Spring Boot 3.3.5 (Java 21)**, **Oracle Database 23c Free**, **Flyway**, **Apache Kafka (KRaft)**, and **Micrometer / Spring Boot Actuator**. Domain modules are isolated by package boundary and communicate synchronously via service interfaces within a single deployable unit, and asynchronously via the **Transactional Outbox** backed by Kafka.

---

## 1. Layered Architecture

```mermaid
flowchart TD
    Client["Client / JMeter / Payment Gateway Webhook"] --> Filters["HTTP Filter Chain: CorrelationIdFilter -> LoginRateLimitFilter -> JwtAuthenticationFilter"]
    Filters --> Security["Spring Security 6 Stateless RBAC & Method Security"]
    Security --> Controllers["REST Controllers (@RestController + Jakarta @Valid)"]
    Controllers --> Services["Application Services & Strategy Orchestrators"]
    Services --> State["Domain State Machine (StateTransitionEnforcer) & OutboxService"]
    Services --> ExternalIO["External Gateway Client (MockPaymentGateway) - Strictly Outside DB Tx"]
    Services --> Repos["Spring Data JPA Repositories & Native SQL"]
    Repos --> Hikari["HikariCP Connection Pool"]
    Hikari --> Oracle["Oracle 23c Free (Flyway V1..V25)"]
    OutboxPoller["OutboxPublisherService (@Scheduled FOR UPDATE SKIP LOCKED)"] --> Repos
    OutboxPoller --> KafkaProd["KafkaDomainEventPublisher (ACK Wait)"]
    KafkaProd --> Kafka["Apache Kafka (reservation-events, booking-events, payment-events)"]
    Kafka --> Consumer["NotificationConsumer (@KafkaListener Manual ACK)"]
    Consumer --> Dedup["NotificationProcessingService (processed_events UNIQUE event_id)"]
    Services --> Metrics["BookingMetricsService & HikariCP Micrometer -> /actuator/prometheus"]
```

### Layer Responsibilities
1. **Cross-Cutting HTTP Edge (`config/`):**
   - `CorrelationIdFilter`: Propagates/generates `X-Correlation-Id` in SLF4J MDC for structured per-request tracing.
   - `LoginRateLimitFilter`: Protects `/api/auth/login` with per-client window limits and `Retry-After`.
   - `JwtAuthenticationFilter` + `SecurityConfig`: Stateless `SessionCreationPolicy.STATELESS` JWT verification, CORS allowlist (`Authorization`, `Content-Type`, `Idempotency-Key`), `401`/`403` JSON handlers (`JwtAuthenticationEntryPoint`, `CustomAccessDeniedHandler`), and method-level `@PreAuthorize` enforcement.
2. **Presentation (`*/controller/`):** Thin REST controllers accepting Jakarta-validated DTOs (`@Valid`) and returning consistent `ApiResponse<T>` JSON envelopes, with `GlobalExceptionHandler` translating domain/concurrency exceptions into `ApiError`.
3. **Business & Transaction Orchestration (`*/service/`):**
   - `spring.jpa.open-in-view: false` guarantees Hibernate sessions never span HTTP serialization.
   - `ReservationService` delegates seat acquisition to pluggable `SeatReservationStrategy` implementations (`CONDITIONAL_UPDATE` default).
   - `PaymentService` and `BookingCancellationService` split DB work and remote gateway calls (`createPaymentAttemptTx` -> outside-Tx `paymentGateway` -> `applyGatewayOutcomeTx`) guarded by `TransactionSynchronizationManager.isActualTransactionActive()`.
   - `StateTransitionEnforcer` centralizes legal state transitions across `ReservationStatus`, `BookingStatus`, `PaymentStatus`, and `ShowSeatStatus`.
4. **Persistence & Messaging (`*/repository/`, `messaging/`):**
   - Oracle 23c Free accessed via HikariCP + Hibernate 6 + Flyway (`V1` through `V25`).
   - `OutboxService` (`Propagation.MANDATORY`) writes domain events to `outbox_events` inside the exact same ACID transaction as domain state changes.
   - `OutboxPublisherService` polls unpublished rows using `FOR UPDATE SKIP LOCKED`, waits synchronously for Kafka broker ACK, and sets `published_at`.

---

## 2. Module Boundaries

| Package (`com.ticketbooking.*`) | Owns (Entities / Services / API) | Boundary Rules |
| :--- | :--- | :--- |
| `auth` | Registration, login, JWT minting, rotating SHA-256 `RefreshToken` | Issues tokens for `user`; never embeds booking/payment logic |
| `user` | `User`, profile lookup/update, admin RBAC endpoints | Owns user credentials/roles (`CUSTOMER`, `ADMIN`, `THEATRE_MANAGER`) |
| `movie` | `Movie` catalog CRUD & search (`title`, `language`, `genre`) | Read-only catalog referenced by `show` |
| `theatre` | `Theatre`, `Screen`, `manager_id` venue management | Admin & assigned `THEATRE_MANAGER` ownership boundary |
| `seat` | Physical `Seat` layout blueprint (`seat_row`, `seat_number`, `seat_type`) | Static screen geometry; live inventory state lives in `show` (`show_seats`) |
| `show` | `Show`, `ShowSeat`, schedule conflict checks, DTO summaries | Owns per-show pricing and seat inventory (`AVAILABLE`, `HELD`, `BOOKED`) |
| `reservation` | `Reservation`, `ReservationSeat`, `SeatReservationStrategy` (A/B/C), `ExpiryService` | Owns temporary holds with UTC TTL & atomic seat claiming/reclaim |
| `booking` | `Booking`, `BookingEvent`, `BookingService`, `BookingCancellationService` | Owns order lifecycle (`PENDING_PAYMENT`, `CONFIRMED`, `CANCELLED`, `FAILED`, `EXPIRED`) |
| `payment` | `Payment`, `PaymentEvent`, `PaymentRefund`, `PaymentGateway`, `PaymentReconciliationService` | Owns payment attempts, webhooks, compensation, and reconciliation |
| `messaging` | `DomainEvent` hierarchy, `OutboxService`, `OutboxPublisherService`, `KafkaDomainEventPublisher`, `KafkaTopics` | Reliable delivery & event serialization across domain modules |
| `messaging.notification` | `NotificationConsumer`, `NotificationProcessingService`, `ProcessedEvent`, `NotificationSender` | Idempotent event consumption & side-effect deduplication |
| `common` | `ApiResponse`, `ApiError`, `PageResponse`, `GlobalExceptionHandler`, `StateTransitionEnforcer`, `BookingMetricsService`, `AuditableEntity` | Shared primitives; contains zero domain business workflows |
| `config` | Security, JWT/RateLimit/Correlation filters, JPA Auditing | Cross-cutting infrastructure wiring |

---

## 3. Core Sequence Diagrams

### 3.1 Seat Reservation Flow (`POST /api/reservations`, Strategy C Default)

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant API as ReservationController
    participant Svc as ReservationService
    participant Strat as ConditionalUpdateSeatReservationStrategy
    participant DB as Oracle DB (reservations, show_seats)
    participant Outbox as OutboxService

    Customer->>API: POST /api/reservations (showId, showSeatIds, idempotencyKey)
    API->>Svc: createReservation(request, auth)
    Svc->>Strat: reserveSeats(request, user)
    Note over Strat: Sort showSeatIds ascending to prevent deadlock
    Strat->>DB: BEGIN TX
    Strat->>DB: Check (user_id, idempotency_key) in reservations
    alt Duplicate idempotencyKey
        DB-->>Strat: Existing Reservation row
        Strat-->>Customer: 201 Created (Idempotent replay)
    else New Reservation
        Strat->>DB: INSERT INTO reservations (status='HELD', expires_at=now+TTL)
        Strat->>DB: UPDATE show_seats SET status='HELD', reservation_id=:resId (WHERE AVAILABLE or hold expired)
        alt updatedRows != sortedIds.size()
            Note over Strat,DB: Partial or contended seat detected -> Rollback all
            Strat->>DB: ROLLBACK TX
            Strat-->>API: Throw SeatUnavailableException
            API-->>Customer: 409 Conflict (SEAT_UNAVAILABLE)
        else All seats claimed atomically
            Strat->>DB: INSERT INTO reservation_seats + decrement shows.available_seats
            Strat->>Outbox: enqueue(RESERVATION, ReservationCreated)
            Outbox->>DB: INSERT INTO outbox_events (PENDING, published_at=NULL)
            Strat->>DB: COMMIT TX
            API-->>Customer: 201 Created (ReservationResponse)
        end
    end
```

### 3.2 Payment Confirmation Flow (`POST /api/payments/initiate` - No Tx Spanning Gateway I/O)

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant Ctrl as PaymentController
    participant PaySvc as PaymentService
    participant DB as Oracle DB
    participant GW as PaymentGateway (External I/O)
    participant Outbox as OutboxService

    Customer->>Ctrl: POST /api/payments/initiate (bookingId, method, idempotencyKey)
    Ctrl->>PaySvc: initiatePayment(request, auth)

    rect rgb(235, 245, 255)
        Note over PaySvc,DB: PHASE 1 - Short DB Transaction
        PaySvc->>DB: BEGIN TX 1
        PaySvc->>DB: Validate booking is PENDING_PAYMENT + reservation unexpired
        PaySvc->>DB: INSERT payments (status='INITIATED') + payment_events (PAYMENT_INITIATED)
        PaySvc->>DB: COMMIT TX 1 (Hikari connection released)
    end

    Note over PaySvc,GW: PHASE 2 - External I/O outside DB transaction (isActualTransactionActive == false)
    PaySvc->>GW: initiatePayment(gatewayRequest)
    GW-->>PaySvc: PaymentGatewayResult (SUCCESS / PENDING / FAILURE / Timeout)

    rect rgb(235, 255, 240)
        Note over PaySvc,DB: PHASE 3 - Short Conditional Settlement Transaction
        PaySvc->>DB: BEGIN TX 2
        PaySvc->>DB: Conditional UPDATE reservations SET status='CONFIRMED' WHERE status='HELD' AND expires_at >= now
        PaySvc->>DB: Conditional UPDATE show_seats SET status='BOOKED' WHERE reservation_id=:resId AND status IN ('HELD','LOCKED')
        PaySvc->>DB: Conditional UPDATE bookings SET status='CONFIRMED' WHERE status='PENDING_PAYMENT'
        PaySvc->>DB: UPDATE payments SET status='SUCCESS' + INSERT payment_events & booking_events
        PaySvc->>Outbox: enqueue(BOOKING, BookingConfirmed)
        PaySvc->>DB: COMMIT TX 2
    end
    Ctrl-->>Customer: 201 Created (PaymentResponse status=SUCCESS)
```

*(For asynchronous `PENDING` gateway payments, `POST /api/payments/{paymentId}/callback` runs Phase 3 via `applyCallbackTx` using conditional updates so duplicate webhooks become idempotent `PAYMENT_DUPLICATE_CALLBACK` no-ops; stuck `PENDING` attempts are swept by `PaymentReconciliationService.reconcileStuckBatch()`, which also calls `paymentGateway.queryPaymentStatus(...)` strictly outside any DB transaction.)*

### 3.3 Late Payment Compensation Flow (Payment Succeeds After Hold Expiry or Reassignment)

```mermaid
sequenceDiagram
    autonumber
    actor Gateway as Payment Gateway / Callback
    participant PaySvc as PaymentService
    participant DB as Oracle DB
    participant GW as PaymentGateway (Refund API)

    Gateway->>PaySvc: Callback SUCCESS (or Phase 3 after Gateway SUCCESS)
    rect rgb(255, 245, 240)
        Note over PaySvc,DB: Attempt Conditional Settlement
        PaySvc->>DB: BEGIN TX
        PaySvc->>DB: UPDATE reservations SET status='CONFIRMED' WHERE id=:resId AND status='HELD' AND expires_at >= now
        DB-->>PaySvc: updatedRows = 0 (or show_seats reassigned to another reservation)
        PaySvc->>DB: ROLLBACK TX (Throw CompensationRequiredException)
    end

    rect rgb(255, 240, 245)
        Note over PaySvc,DB: Compensation Tx A - Mark Refund Required & Close Booking
        PaySvc->>DB: BEGIN TX A
        PaySvc->>DB: UPDATE payments SET status='REFUND_REQUIRED' + INSERT payment_events (PAYMENT_REFUND_REQUIRED)
        PaySvc->>DB: UPDATE bookings SET status='EXPIRED' or 'FAILED' + INSERT booking_events
        PaySvc->>DB: Insert PaymentRefund (status='PENDING')
        PaySvc->>DB: COMMIT TX A (Connections & locks released)
    end

    Note over PaySvc,GW: External Refund I/O strictly outside DB Transaction
    PaySvc->>GW: refundPayment(PaymentRefundRequest)
    GW-->>PaySvc: Refund Success (gatewayRefundId)

    rect rgb(240, 255, 245)
        Note over PaySvc,DB: Compensation Tx B - Finalize Ledger
        PaySvc->>DB: BEGIN TX B
        PaySvc->>DB: UPDATE payment_refunds SET status='COMPLETED' + UPDATE payments SET status='REFUNDED'
        PaySvc->>DB: INSERT payment_events (PAYMENT_REFUNDED)
        PaySvc->>DB: COMMIT TX B
    end
    PaySvc-->>Gateway: 409 Conflict (Late payment compensated & refunded)
```

### 3.4 Transactional Outbox & Idempotent Kafka Consumer Flow

```mermaid
sequenceDiagram
    autonumber
    participant BizSvc as Domain Service (Reservation / Booking / Payment)
    participant OutboxSvc as OutboxService
    participant DB as Oracle DB (outbox_events, processed_events)
    participant Poller as OutboxPublisherService (@Scheduled)
    participant Kafka as Apache Kafka Broker
    participant Consumer as NotificationConsumer
    participant NotifSvc as NotificationProcessingService

    BizSvc->>OutboxSvc: enqueue(aggregateType, DomainEvent) [MANDATORY Tx]
    OutboxSvc->>DB: INSERT INTO outbox_events (status='PENDING', published_at=NULL, topic)
    BizSvc->>DB: COMMIT Domain + Outbox Tx atomically

    loop Every fixedDelayMs (2000ms)
        Poller->>DB: BEGIN REQUIRES_NEW TX
        Poller->>DB: SELECT ... FROM outbox_events WHERE published_at IS NULL AND status='PENDING' FETCH FIRST :batchSize FOR UPDATE SKIP LOCKED
        loop For each claimed OutboxEvent
            Poller->>Kafka: publish(topic, key=aggregateId, DomainEvent).get(timeout)
            alt Broker ACK received
                Kafka-->>Poller: RecordMetadata ACK
                Poller->>DB: SET published_at=now, processed_at=now, status='PROCESSED'
            else Send failure / timeout
                Poller->>DB: Increment retry_count (or mark FAILED at maxRetries)
            end
        end
        Poller->>DB: COMMIT TX (release SKIP LOCKED locks)
    end

    Kafka-->>Consumer: Deliver ConsumerRecord (manual ACK mode)
    Consumer->>NotifSvc: processEvent(event, consumerGroup, topic, partition, offset)
    NotifSvc->>DB: BEGIN TX
    NotifSvc->>DB: INSERT INTO processed_events (UNIQUE event_id)
    alt Duplicate event_id (exists or DataIntegrityViolationException)
        NotifSvc->>DB: ROLLBACK / Skip notification
        Consumer->>Kafka: acknowledgment.acknowledge()
    else First-time delivery
        NotifSvc->>NotifSvc: notificationSender.sendNotification(event)
        NotifSvc->>DB: COMMIT TX
        Consumer->>Kafka: acknowledgment.acknowledge()
    end
```
