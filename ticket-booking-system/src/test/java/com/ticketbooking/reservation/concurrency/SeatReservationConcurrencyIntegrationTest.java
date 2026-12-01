package com.ticketbooking.reservation.concurrency;

import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest.CallbackStatus;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.entity.PaymentRefundStatus;
import com.ticketbooking.payment.entity.PaymentStatus;
import com.ticketbooking.payment.gateway.MockPaymentGateway;
import com.ticketbooking.payment.repository.PaymentRefundRepository;
import com.ticketbooking.payment.repository.PaymentRepository;
import com.ticketbooking.payment.service.PaymentService;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.repository.ReservationSeatRepository;
import com.ticketbooking.reservation.service.ExpiryService;
import com.ticketbooking.reservation.service.SeatReservationStrategy;
import com.ticketbooking.reservation.service.impl.ConditionalUpdateSeatReservationStrategy;
import com.ticketbooking.reservation.service.impl.JvmLockSeatReservationStrategy;
import com.ticketbooking.reservation.service.impl.PessimisticLockSeatReservationStrategy;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.repository.TheatreRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 17: Comprehensive Concurrency Test Suite.
 *
 * <p>Executes multithreaded seat reservation workloads using {@link ExecutorService},
 * {@link CountDownLatch} (start-gate synchronization), and {@link Future} to verify
 * zero double bookings, atomicity, deadlock prevention, and database-level invariants
 * across all three reservation strategies:
 * <ul>
 *   <li>Strategy A: {@link JvmLockSeatReservationStrategy} (JVM ReentrantLock per show)</li>
 *   <li>Strategy B: {@link PessimisticLockSeatReservationStrategy} (SELECT ... FOR UPDATE with ascending seat sorting)</li>
 *   <li>Strategy C: {@link ConditionalUpdateSeatReservationStrategy} (Atomic Conditional UPDATE WHERE status='AVAILABLE')</li>
 * </ul>
 */
@Slf4j
@Tag("concurrency")
@DisplayName("Task 17: Seat Reservation Concurrency & Invariant Verification Suite")
class SeatReservationConcurrencyIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private JvmLockSeatReservationStrategy jvmLockStrategy;

    @Autowired
    private PessimisticLockSeatReservationStrategy pessimisticLockStrategy;

    @Autowired
    private ConditionalUpdateSeatReservationStrategy conditionalUpdateStrategy;

    @Autowired
    private TheatreRepository theatreRepository;

    @Autowired
    private ScreenRepository screenRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private ShowRepository showRepository;

    @Autowired
    private ShowSeatRepository showSeatRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private ReservationSeatRepository reservationSeatRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private BookingService bookingService;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private PaymentRefundRepository paymentRefundRepository;

    @Autowired
    private ExpiryService expiryService;

    @Autowired
    private MockPaymentGateway mockPaymentGateway;

    // =========================================================================
    // SCENARIO 1: One Seat, 100 Distinct Customers
    // Exactly 1 success, 99 conflicts.
    // =========================================================================

    @Test
    @DisplayName("Scenario 1: 1 seat contested by 100 concurrent customers -> exactly 1 success, 99 conflicts [Strategy C]")
    void scenario1_oneSeat100Customers_strategyC() throws Exception {
        runScenario1(conditionalUpdateStrategy);
    }

    @Test
    @DisplayName("Scenario 1: 1 seat contested by 100 concurrent customers -> exactly 1 success, 99 conflicts [Strategy B]")
    void scenario1_oneSeat100Customers_strategyB() throws Exception {
        runScenario1(pessimisticLockStrategy);
    }

    @Test
    @DisplayName("Scenario 1: 1 seat contested by 100 concurrent customers -> exactly 1 success, 99 conflicts [Strategy A]")
    void scenario1_oneSeat100Customers_strategyA() throws Exception {
        runScenario1(jvmLockStrategy);
    }

    private void runScenario1(SeatReservationStrategy strategy) throws Exception {
        int customerCount = 100;
        TestData data = createTestData(1, customerCount);
        Long targetSeatId = data.showSeats().get(0).getId();

        ExecutorService executor = Executors.newFixedThreadPool(30);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(customerCount);

        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Future<ReservationResponse>> futures = new ArrayList<>(customerCount);

        for (int i = 0; i < customerCount; i++) {
            final User customer = data.users().get(i);
            final String idempotencyKey = UUID.randomUUID().toString();

            futures.add(executor.submit(() -> {
                startGate.await(); // Simultaneous release
                try {
                    CreateReservationRequest request = new CreateReservationRequest(
                            data.show().getId(), List.of(targetSeatId), idempotencyKey
                    );
                    ReservationResponse response = strategy.reserveSeats(request, customer.getId());
                    successes.incrementAndGet();
                    return response;
                } catch (SeatUnavailableException sue) {
                    conflicts.incrementAndGet();
                    return null;
                } finally {
                    doneGate.countDown();
                }
            }));
        }

        startGate.countDown(); // Fire all 100 threads concurrently
        boolean finished = doneGate.await(30, TimeUnit.SECONDS);
        assertThat(finished).isTrue();
        executor.shutdown();

        // 1. Assert Outcome: Exactly 1 winner, exactly 99 conflicts
        assertThat(successes.get()).as("Exactly 1 customer must succeed in reserving the seat").isEqualTo(1);
        assertThat(conflicts.get()).as("Exactly 99 customers must receive conflict (seat unavailable)").isEqualTo(99);

        // 2. Strict Database SQL Invariant Assertions
        assertDatabaseInvariants(data.show().getId(), 1, 1);
    }

    // =========================================================================
    // SCENARIO 2: Five Seats, 100 Customers
    // Exactly 5 successes with 5 distinct seats.
    // =========================================================================

    @Test
    @DisplayName("Scenario 2: 5 seats contested by 100 concurrent customers -> exactly 5 successes with 5 distinct seats [Strategy C]")
    void scenario2_fiveSeats100Customers_strategyC() throws Exception {
        runScenario2(conditionalUpdateStrategy);
    }

    @Test
    @DisplayName("Scenario 2: 5 seats contested by 100 concurrent customers -> exactly 5 successes with 5 distinct seats [Strategy B]")
    void scenario2_fiveSeats100Customers_strategyB() throws Exception {
        runScenario2(pessimisticLockStrategy);
    }

    @Test
    @DisplayName("Scenario 2: 5 seats contested by 100 concurrent customers -> exactly 5 successes with 5 distinct seats [Strategy A]")
    void scenario2_fiveSeats100Customers_strategyA() throws Exception {
        runScenario2(jvmLockStrategy);
    }

    private void runScenario2(SeatReservationStrategy strategy) throws Exception {
        int seatCount = 5;
        int customerCount = 100;
        TestData data = createTestData(seatCount, customerCount);
        List<Long> availableSeatIds = data.showSeats().stream().map(ShowSeat::getId).toList();

        ExecutorService executor = Executors.newFixedThreadPool(30);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(customerCount);

        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        ConcurrentHashMap<Long, Long> acquiredSeatToUserMap = new ConcurrentHashMap<>();

        for (int i = 0; i < customerCount; i++) {
            final User customer = data.users().get(i);
            // Each customer picks 1 seat from the pool of 5 (e.g. round-robin distribution of requested target)
            final Long requestedSeatId = availableSeatIds.get(i % seatCount);
            final String idempotencyKey = UUID.randomUUID().toString();

            executor.submit(() -> {
                try {
                    startGate.await();
                    CreateReservationRequest request = new CreateReservationRequest(
                            data.show().getId(), List.of(requestedSeatId), idempotencyKey
                    );
                    ReservationResponse response = strategy.reserveSeats(request, customer.getId());
                    successes.incrementAndGet();
                    acquiredSeatToUserMap.put(requestedSeatId, customer.getId());
                } catch (SeatUnavailableException sue) {
                    conflicts.incrementAndGet();
                } catch (Exception e) {
                    conflicts.incrementAndGet();
                } finally {
                    doneGate.countDown();
                }
            });
        }

        startGate.countDown();
        boolean finished = doneGate.await(30, TimeUnit.SECONDS);
        assertThat(finished).isTrue();
        executor.shutdown();

        // 1. Assert Outcome: Exactly 5 successes, 95 conflicts
        assertThat(successes.get()).as("Exactly 5 reservations must succeed").isEqualTo(5);
        assertThat(successes.get() + conflicts.get()).as("All 100 requests must complete").isEqualTo(customerCount);

        // 2. Assert All 5 Acquired Seats are Distinct
        assertThat(acquiredSeatToUserMap.keySet()).as("All 5 distinct seats must be acquired").hasSize(5);

        // 3. Strict Database SQL Invariant Assertions
        assertDatabaseInvariants(data.show().getId(), 5, 1);
    }

    // =========================================================================
    // SCENARIO 3: Ten Seats, 50 Customers requesting 2 seats each
    // At most 5 successes, no partial reservation, no duplicate seat.
    // =========================================================================

    @Test
    @DisplayName("Scenario 3: 10 seats, 50 customers requesting pairs of seats -> at most 5 successes, zero partial holds [Strategy C]")
    void scenario3_tenSeats50Customers_twoSeatsEach_strategyC() throws Exception {
        runScenario3(conditionalUpdateStrategy);
    }

    @Test
    @DisplayName("Scenario 3: 10 seats, 50 customers requesting pairs of seats -> at most 5 successes, zero partial holds [Strategy B]")
    void scenario3_tenSeats50Customers_twoSeatsEach_strategyB() throws Exception {
        runScenario3(pessimisticLockStrategy);
    }

    @Test
    @DisplayName("Scenario 3: 10 seats, 50 customers requesting pairs of seats -> at most 5 successes, zero partial holds [Strategy A]")
    void scenario3_tenSeats50Customers_twoSeatsEach_strategyA() throws Exception {
        runScenario3(jvmLockStrategy);
    }

    private void runScenario3(SeatReservationStrategy strategy) throws Exception {
        int seatCount = 10;
        int customerCount = 50;
        TestData data = createTestData(seatCount, customerCount);
        List<Long> seatIds = data.showSeats().stream().map(ShowSeat::getId).toList();

        ExecutorService executor = Executors.newFixedThreadPool(25);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(customerCount);

        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<ReservationResponse> successfulReservations = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < customerCount; i++) {
            final User customer = data.users().get(i);
            // Overlapping pairs: customers request [seat_j, seat_{j+1}]
            int idx1 = (i * 2) % (seatCount - 1);
            int idx2 = idx1 + 1;
            final List<Long> requestedPair = List.of(seatIds.get(idx1), seatIds.get(idx2));
            final String idempotencyKey = UUID.randomUUID().toString();

            executor.submit(() -> {
                try {
                    startGate.await();
                    CreateReservationRequest request = new CreateReservationRequest(
                            data.show().getId(), requestedPair, idempotencyKey
                    );
                    ReservationResponse response = strategy.reserveSeats(request, customer.getId());
                    successes.incrementAndGet();
                    successfulReservations.add(response);
                } catch (SeatUnavailableException sue) {
                    conflicts.incrementAndGet();
                } catch (Exception e) {
                    conflicts.incrementAndGet();
                } finally {
                    doneGate.countDown();
                }
            });
        }

        startGate.countDown();
        boolean finished = doneGate.await(30, TimeUnit.SECONDS);
        assertThat(finished).isTrue();
        executor.shutdown();

        // 1. Assert Outcome: Total winners can NEVER exceed totalSeats / seatsPerReservation = 10 / 2 = 5
        assertThat(successes.get()).as("At most 5 reservations can succeed for 10 total seats").isLessThanOrEqualTo(5);
        assertThat(successes.get() + conflicts.get()).as("All 50 customer requests must complete").isEqualTo(50);

        // 2. Assert Atomicity (Zero Partial Holds): Every successful reservation has exactly 2 seats
        for (ReservationResponse res : successfulReservations) {
            assertThat(res.seats()).as("Every successful reservation must hold exactly 2 seats (all-or-nothing)").hasSize(2);
        }

        // 3. Strict Database SQL Invariant Assertions
        assertDatabaseInvariants(data.show().getId(), successes.get(), 2);
    }

    // =========================================================================
    // SCENARIO 4: Deadlock Observation & Sorted Order Elimination
    // Tx A locks A10 then A11; Tx B locks A11 then A10.
    // Observe ORA-00060 deadlock or lock timeout, then show sorted ordering eliminates it.
    // =========================================================================

    @Test
    @DisplayName("Scenario 4: Unsorted lock ordering induces cyclic deadlock / lock failure; sorted order completely eliminates it")
    void scenario4_deadlockDetection_and_sortedOrderingElimination() throws Exception {
        TestData data = createTestData(2, 2);
        Long idA10 = data.showSeats().get(0).getId();
        Long idA11 = data.showSeats().get(1).getId();

        // Ensure idA10 < idA11 for canonical sorting
        if (idA10 > idA11) {
            Long temp = idA10;
            idA10 = idA11;
            idA11 = temp;
        }

        // Part 1: Demonstrate that reversed lock acquisition (Tx1: A10->A11, Tx2: A11->A10) creates contention/deadlock
        CountDownLatch tx1HeldA10 = new CountDownLatch(1);
        CountDownLatch tx2HeldA11 = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);

        AtomicInteger deadlockOrTimeoutCount = new AtomicInteger();
        AtomicInteger successCount = new AtomicInteger();

        ExecutorService executor = Executors.newFixedThreadPool(2);

        // Transaction 1: Locks A10 first, then waits for Tx 2 to lock A11, then tries to lock A11
        final Long seat10 = idA10;
        final Long seat11 = idA11;
        executor.submit(() -> {
            TransactionTemplate tt = new TransactionTemplate(transactionManager);
            try {
                tt.execute(status -> {
                    // Lock A10
                    showSeatRepository.findByIdInWithPessimisticLock(List.of(seat10));
                    tx1HeldA10.countDown();
                    try {
                        tx2HeldA11.await(5, TimeUnit.SECONDS);
                        Thread.sleep(100); // Allow Tx 2 to reach its lock attempt
                    } catch (InterruptedException ignored) {}

                    // Now try to lock A11 (held by Tx 2) -> creates wait
                    showSeatRepository.findByIdInWithPessimisticLock(List.of(seat11));
                    return null;
                });
                successCount.incrementAndGet();
            } catch (Exception e) {
                log.info("Transaction 1 caught expected lock/deadlock failure: {}", e.getClass().getSimpleName());
                deadlockOrTimeoutCount.incrementAndGet();
            } finally {
                doneLatch.countDown();
            }
        });

        // Transaction 2: Locks A11 first, then waits for Tx 1 to lock A10, then tries to lock A10
        executor.submit(() -> {
            TransactionTemplate tt = new TransactionTemplate(transactionManager);
            try {
                tt.execute(status -> {
                    // Lock A11 first (reverse order!)
                    showSeatRepository.findByIdInWithPessimisticLock(List.of(seat11));
                    tx2HeldA11.countDown();
                    try {
                        tx1HeldA10.await(5, TimeUnit.SECONDS);
                        Thread.sleep(100);
                    } catch (InterruptedException ignored) {}

                    // Now try to lock A10 (held by Tx 1) -> creates cyclic wait / ORA-00060 or lock timeout!
                    showSeatRepository.findByIdInWithPessimisticLock(List.of(seat10));
                    return null;
                });
                successCount.incrementAndGet();
            } catch (Exception e) {
                log.info("Transaction 2 caught expected lock/deadlock failure: {}", e.getClass().getSimpleName());
                deadlockOrTimeoutCount.incrementAndGet();
            } finally {
                doneLatch.countDown();
            }
        });

        doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        // At least one transaction must fail due to cyclic lock dependency (deadlock or lock timeout)
        assertThat(deadlockOrTimeoutCount.get()).as("At least one transaction must encounter deadlock or lock timeout").isGreaterThanOrEqualTo(1);

        // Part 2: Demonstrate that strict ascending sort order completely eliminates deadlock
        TestData sortedData = createTestData(2, 2);
        Long sortedA10 = sortedData.showSeats().get(0).getId();
        Long sortedA11 = sortedData.showSeats().get(1).getId();
        if (sortedA10 > sortedA11) {
            Long tmp = sortedA10;
            sortedA10 = sortedA11;
            sortedA11 = tmp;
        }

        // Both transactions request [A10, A11] in canonical ascending order via PessimisticLockSeatReservationStrategy
        ExecutorService sortedExecutor = Executors.newFixedThreadPool(2);
        CountDownLatch sortedStart = new CountDownLatch(1);
        CountDownLatch sortedDone = new CountDownLatch(2);
        AtomicInteger sortedSuccess = new AtomicInteger();
        AtomicInteger sortedConflict = new AtomicInteger();

        for (int i = 0; i < 2; i++) {
            final User user = sortedData.users().get(i);
            final Long s1 = sortedA10;
            final Long s2 = sortedA11;
            sortedExecutor.submit(() -> {
                try {
                    sortedStart.await();
                    pessimisticLockStrategy.reserveSeats(
                            new CreateReservationRequest(sortedData.show().getId(), List.of(s1, s2), UUID.randomUUID().toString()),
                            user.getId()
                    );
                    sortedSuccess.incrementAndGet();
                } catch (SeatUnavailableException e) {
                    sortedConflict.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    sortedDone.countDown();
                }
            });
        }

        sortedStart.countDown();
        sortedDone.await(15, TimeUnit.SECONDS);
        sortedExecutor.shutdown();

        // One winner acquired both seats sequentially without any deadlock, and second safely received conflict!
        assertThat(sortedSuccess.get()).isEqualTo(1);
        assertThat(sortedConflict.get()).isEqualTo(1);
    }

    // =========================================================================
    // SCENARIO 5: Payment vs Expiry Race (Task 21 Full End-to-End Race)
    // Verify atomic conditional updates guarantee only one winner & seats never confirmed twice.
    // =========================================================================

    @Test
    @DisplayName("Scenario 5: Payment Callback vs Expiry Worker racing simultaneously (10 trials) -> never both win, seats never confirmed twice")
    void scenario5_paymentVsExpiryRace() throws Exception {
        int trials = 10;
        int totalPaymentWins = 0;
        int totalExpiryWins = 0;

        for (int trial = 0; trial < trials; trial++) {
            final int trialNum = trial;
            mockPaymentGateway.reset();
            mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.PENDING, 0, false, null);

            TestData data = createTestData(2, 1);
            User customer = data.users().get(0);
            var auth = new UsernamePasswordAuthenticationToken(customer.getEmail(), null, List.of());

            ShowSeat seat1 = data.showSeats().get(0);
            ShowSeat seat2 = data.showSeats().get(1);

            // 1. Hold seats
            ReservationResponse res = conditionalUpdateStrategy.reserveSeats(
                    new CreateReservationRequest(data.show().getId(), List.of(seat1.getId(), seat2.getId()), UUID.randomUUID().toString()),
                    customer.getId()
            );

            // 2. Create Booking (PENDING_PAYMENT) and initiate PENDING Payment
            var bookingResp = bookingService.createBooking(
                    new CreateBookingRequest(res.id(), UUID.randomUUID().toString()), auth);
            var paymentResp = paymentService.initiatePayment(
                    new InitiatePaymentRequest(bookingResp.id(), PaymentMethod.UPI, UUID.randomUUID().toString(), "INR"), auth);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch readyGate = new CountDownLatch(2);
            CountDownLatch startGate = new CountDownLatch(1);
            CountDownLatch doneGate = new CountDownLatch(2);

            AtomicInteger confirmedCount = new AtomicInteger();
            AtomicInteger expiredCount = new AtomicInteger();

            Instant expiryClock = res.expiresAt().plusSeconds(5);

            // Worker A: Payment Callback attempts settlement (Payment->SUCCESS, Reservation->CONFIRMED, Seats->BOOKED, Booking->CONFIRMED)
            executor.submit(() -> {
                try {
                    readyGate.countDown();
                    startGate.await();
                    paymentService.processCallback(
                            paymentResp.id(),
                            new PaymentCallbackRequest(CallbackStatus.SUCCESS, paymentResp.transactionReference(),
                                    "MOCK-RACE-" + UUID.randomUUID().toString().substring(0, 8), null, "{}"),
                            "CONCURRENT_WEBHOOK"
                    );
                    confirmedCount.incrementAndGet();
                } catch (InvalidStateException e) {
                    log.info("Trial {}: Payment callback lost race and compensated cleanly: {}", trialNum, e.getMessage());
                } catch (Exception e) {
                    log.error("Trial {}: Unexpected payment worker error", trialNum, e);
                } finally {
                    doneGate.countDown();
                }
            });

            // Worker B: Expiry Worker attempts expiration (Reservation->EXPIRED, Seats->AVAILABLE, Booking->EXPIRED)
            executor.submit(() -> {
                try {
                    readyGate.countDown();
                    startGate.await();
                    TransactionTemplate tt = new TransactionTemplate(transactionManager);
                    boolean won = Boolean.TRUE.equals(tt.execute(status ->
                            expiryService.expireSingleReservation(res.id(), expiryClock)
                    ));
                    if (won) {
                        expiredCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    log.info("Trial {}: Expiry worker lost or rolled back: {}", trialNum, e.getMessage());
                } finally {
                    doneGate.countDown();
                }
            });

            readyGate.await(5, TimeUnit.SECONDS);
            startGate.countDown();
            doneGate.await(15, TimeUnit.SECONDS);
            executor.shutdown();

            // Invariant 1: Exactly one worker wins the lock race (never both!)
            assertThat(confirmedCount.get() + expiredCount.get())
                    .as("Trial %d: Payment callback and Expiry worker must never both win", trial)
                    .isEqualTo(1);

            Reservation finalRes = reservationRepository.findById(res.id()).orElseThrow();
            var finalBooking = bookingRepository.findById(bookingResp.id()).orElseThrow();
            var finalPayment = paymentRepository.findById(paymentResp.id()).orElseThrow();

            // Invariant 2: Seats are never confirmed more than once
            Integer confirmEvents = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM booking_events WHERE booking_id = ? AND event_type = 'BOOKING_CONFIRMED'",
                    Integer.class, bookingResp.id());
            assertThat(confirmEvents).isLessThanOrEqualTo(1);

            if (confirmedCount.get() == 1) {
                totalPaymentWins++;
                assertThat(finalRes.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
                assertThat(finalBooking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
                assertThat(finalPayment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
                assertThat(showSeatRepository.findById(seat1.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.BOOKED);
                assertThat(showSeatRepository.findById(seat2.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.BOOKED);
                assertThat(confirmEvents).isEqualTo(1);
            } else {
                totalExpiryWins++;
                assertThat(finalRes.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
                assertThat(finalBooking.getStatus()).isEqualTo(BookingStatus.EXPIRED);
                assertThat(finalPayment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
                assertThat(paymentRefundRepository.existsByPaymentIdAndStatus(finalPayment.getId(), PaymentRefundStatus.COMPLETED)).isTrue();
                assertThat(showSeatRepository.findById(seat1.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
                assertThat(showSeatRepository.findById(seat2.getId()).orElseThrow().getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
                assertThat(confirmEvents).isEqualTo(0);
            }
        }

        mockPaymentGateway.reset();
        log.info("Scenario 5 finished {} race trials cleanly: paymentWins={}, expiryWins={}, doubleConfirmations=0",
                trials, totalPaymentWins, totalExpiryWins);
    }

    // =========================================================================
    // SQL Invariant Verifier
    // =========================================================================

    /**
     * Executes strict SQL assertions directly against Oracle DB to mathematically prove:
     * 1. No seat is assigned to two reservations (duplicate assignment count == 0).
     * 2. Total active reservation rows in DB matches expected success count.
     * 3. Total rows in reservation_seats matches expectedTotalSeats.
     * 4. Every held show_seat has a valid reservation_id pointing to an active reservation.
     */
    private void assertDatabaseInvariants(Long showId, int expectedSuccessCount, int seatsPerReservation) {
        // 1. INVARIANT 1: Zero duplicate seat assignments
        List<Long> duplicateSeatIds = jdbcTemplate.queryForList("""
            SELECT rs.show_seat_id
            FROM reservation_seats rs
            JOIN show_seats ss ON rs.show_seat_id = ss.id
            WHERE ss.show_id = ?
            GROUP BY rs.show_seat_id
            HAVING COUNT(*) > 1
        """, Long.class, showId);
        assertThat(duplicateSeatIds).as("CRITICAL INVARIANT: No seat can be assigned to multiple reservations").isEmpty();

        // 2. INVARIANT 2: Reservation rows count matches expected successes
        Integer reservationCount = jdbcTemplate.queryForObject("""
            SELECT COUNT(*) FROM reservations WHERE show_id = ? AND status = 'HELD'
        """, Integer.class, showId);
        assertThat(reservationCount).as("Database reservation count must match successful holds").isEqualTo(expectedSuccessCount);

        // 3. INVARIANT 3: Total reservation_seats matches expectedSuccessCount * seatsPerReservation
        Integer totalReservedSeats = jdbcTemplate.queryForObject("""
            SELECT COUNT(*) FROM reservation_seats rs
            JOIN show_seats ss ON rs.show_seat_id = ss.id
            WHERE ss.show_id = ?
        """, Integer.class, showId);
        assertThat(totalReservedSeats).as("Total held seats in reservation_seats table must match exact total").isEqualTo(expectedSuccessCount * seatsPerReservation);

        // 4. INVARIANT 4: Every held show_seat is in status 'HELD' and has a non-null reservation_id
        Integer heldShowSeatsCount = jdbcTemplate.queryForObject("""
            SELECT COUNT(*) FROM show_seats WHERE show_id = ? AND status = 'HELD' AND reservation_id IS NOT NULL
        """, Integer.class, showId);
        assertThat(heldShowSeatsCount).as("ShowSeat inventory status HELD count must match total reserved seats").isEqualTo(expectedSuccessCount * seatsPerReservation);
    }

    // =========================================================================
    // Test Fixture Generation
    // =========================================================================

    private record TestData(Show show, List<ShowSeat> showSeats, List<User> users) {}

    private TestData createTestData(int seatCount, int userCount) {
        String uid = UUID.randomUUID().toString().substring(0, 8);

        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("PVR Concurrency " + uid)
                .city("Mumbai")
                .address("Versova")
                .build());

        Screen screen = screenRepository.save(Screen.builder()
                .name("Screen " + uid)
                .theatre(theatre)
                .totalSeats(seatCount)
                .build());

        List<Seat> physicalSeats = new ArrayList<>(seatCount);
        for (int i = 0; i < seatCount; i++) {
            physicalSeats.add(seatRepository.save(Seat.builder()
                    .screen(screen)
                    .seatRow("A")
                    .seatNumber(String.valueOf(i + 1))
                    .seatType(SeatType.REGULAR)
                    .build()));
        }

        Movie movie = movieRepository.save(Movie.builder()
                .title("Inception " + uid)
                .description("Sci-fi thriller")
                .durationMinutes(148)
                .language("English")
                .releaseDate(LocalDate.of(2010, 7, 16))
                .genre("Sci-Fi")
                .build());

        Show show = showRepository.save(Show.builder()
                .movie(movie)
                .screen(screen)
                .showTime(Instant.now().plus(2, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(5, ChronoUnit.HOURS))
                .basePrice(BigDecimal.valueOf(250.00))
                .availableSeats(seatCount)
                .status(ShowStatus.SCHEDULED)
                .build());

        List<ShowSeat> showSeats = new ArrayList<>(seatCount);
        for (Seat s : physicalSeats) {
            showSeats.add(showSeatRepository.save(ShowSeat.builder()
                    .show(show)
                    .seat(s)
                    .price(BigDecimal.valueOf(250.00))
                    .status(ShowSeatStatus.AVAILABLE)
                    .build()));
        }

        List<User> users = new ArrayList<>(userCount);
        for (int i = 0; i < userCount; i++) {
            users.add(userRepository.save(User.builder()
                    .email("user_" + UUID.randomUUID() + "@mail.com")
                    .fullName("Customer " + i)
                    .passwordHash("hashed")
                    .role(UserRole.CUSTOMER)
                    .build()));
        }

        return new TestData(show, showSeats, users);
    }
}
