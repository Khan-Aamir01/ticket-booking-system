package com.ticketbooking.messaging.outbox;

import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.booking.dto.CancelBookingRequest;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.service.BookingCancellationService;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.messaging.config.KafkaConfig;
import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.*;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.gateway.MockPaymentGateway;
import com.ticketbooking.payment.service.PaymentService;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.service.ExpiryService;
import com.ticketbooking.reservation.service.ReservationService;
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
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@EmbeddedKafka(
        partitions = 3,
        topics = {
                KafkaTopics.RESERVATION_EVENTS,
                KafkaTopics.BOOKING_EVENTS,
                KafkaTopics.PAYMENT_EVENTS
        }
)
@TestPropertySource(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.admin.auto-create=true",
        "outbox.publisher.enabled=false"
})
@DisplayName("Task 23: Transactional Outbox Pattern & SKIP LOCKED Multi-Worker Integration Tests")
class OutboxPatternIntegrationTest extends AbstractIntegrationTest {

    @Autowired private UserRepository userRepository;
    @Autowired private TheatreRepository theatreRepository;
    @Autowired private ScreenRepository screenRepository;
    @Autowired private SeatRepository seatRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private ShowRepository showRepository;
    @Autowired private ShowSeatRepository showSeatRepository;
    @Autowired private ReservationService reservationService;
    @Autowired private ExpiryService expiryService;
    @Autowired private BookingService bookingService;
    @Autowired private BookingCancellationService bookingCancellationService;
    @Autowired private PaymentService paymentService;
    @Autowired private MockPaymentGateway mockPaymentGateway;
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private OutboxService outboxService;
    @Autowired private OutboxPublisherService outboxPublisherService;
    @Autowired private OutboxProperties outboxProperties;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EmbeddedKafkaBroker embeddedKafkaBroker;

    private User customer;
    private UsernamePasswordAuthenticationToken customerAuth;
    private Show show;
    private ShowSeat showSeatA1;
    private ShowSeat showSeatA2;

    @BeforeEach
    void setUp() {
        mockPaymentGateway.reset();
        outboxProperties.setBatchSize(50);

        customer = userRepository.save(User.builder()
                .email("outbox_" + UUID.randomUUID() + "@mail.com")
                .fullName("Outbox Customer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customerAuth = new UsernamePasswordAuthenticationToken(customer.getEmail(), null, List.of());

        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("IMAX Outbox " + UUID.randomUUID())
                .city("Bengaluru")
                .address("MG Road")
                .build());
        Screen screen = screenRepository.save(Screen.builder()
                .name("Screen 1").theatre(theatre).totalSeats(10).build());
        Seat seat1 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build());
        Seat seat2 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A2").seatType(SeatType.REGULAR).build());
        Movie movie = movieRepository.save(Movie.builder()
                .title("Interstellar")
                .description("Space")
                .durationMinutes(169)
                .language("English")
                .releaseDate(LocalDate.of(2014, 11, 7))
                .genre("Sci-Fi")
                .build());
        show = showRepository.save(Show.builder()
                .movie(movie).screen(screen)
                .showTime(Instant.now().plus(3, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(6, ChronoUnit.HOURS))
                .basePrice(BigDecimal.valueOf(300.00))
                .availableSeats(2)
                .status(ShowStatus.SCHEDULED)
                .build());
        showSeatA1 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(seat1).price(BigDecimal.valueOf(300.00)).status(ShowSeatStatus.AVAILABLE).build());
        showSeatA2 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(seat2).price(BigDecimal.valueOf(300.00)).status(ShowSeatStatus.AVAILABLE).build());
    }

    @AfterEach
    void tearDown() {
        mockPaymentGateway.reset();
        outboxProperties.setBatchSize(50);
    }

    @Test
    @DisplayName("1. All 5 domain events write atomically to outbox_events (published_at NULL) and publish to Kafka with ACK")
    void shouldPersistAllFiveEventsInOutboxAndPublishToKafka() {
        // 1. ReservationCreated on seat reservation
        ReservationResponse res1 = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatA1.getId()), UUID.randomUUID().toString()),
                customerAuth
        );
        var bookingResp = bookingService.createBooking(
                new CreateBookingRequest(res1.id(), UUID.randomUUID().toString()), customerAuth);

        // 2. PaymentFailed on failed gateway attempt
        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.FAILURE, 0, false, "Card declined");
        paymentService.initiatePayment(
                new InitiatePaymentRequest(bookingResp.id(), PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"),
                customerAuth
        );

        // 3. BookingConfirmed on successful retry payment
        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 0, false, null);
        paymentService.initiatePayment(
                new InitiatePaymentRequest(bookingResp.id(), PaymentMethod.UPI, UUID.randomUUID().toString(), "INR"),
                customerAuth
        );

        // 4. BookingCancelled on post-confirmation cancellation
        bookingCancellationService.cancelBooking(
                bookingResp.id(), new CancelBookingRequest("Plans changed"), customerAuth);

        // 5. ReservationExpired on second reservation expiry
        ReservationResponse res2 = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatA2.getId()), UUID.randomUUID().toString()),
                customerAuth
        );
        new TransactionTemplate(transactionManager).execute(status -> {
            expiryService.expireSingleReservation(res2.id(), res2.expiresAt().plusSeconds(10));
            return null;
        });

        // Before publisher runs: all 6 rows (2x ReservationCreated + PaymentFailed + BookingConfirmed + BookingCancelled + ReservationExpired)
        // exist in outbox_events with published_at = NULL and status = PENDING
        List<OutboxEvent> beforePublish = outboxEventRepository.findAll();
        assertThat(beforePublish).hasSize(6);
        assertThat(beforePublish).allSatisfy(row -> {
            assertThat(row.getPublishedAt()).isNull();
            assertThat(row.getStatus()).isEqualTo(OutboxStatus.PENDING);
        });
        assertThat(beforePublish.stream().map(OutboxEvent::getEventType))
                .containsExactlyInAnyOrder(
                        "ReservationCreated",
                        "PaymentFailed",
                        "BookingConfirmed",
                        "BookingCancelled",
                        "ReservationCreated",
                        "ReservationExpired"
                );

        // Run background outbox publisher -> publishes to Kafka, awaits ACK, sets published_at
        int publishedCount = outboxPublisherService.publishPendingBatch();
        assertThat(publishedCount).isEqualTo(6);
        assertThat(outboxEventRepository.countByPublishedAtIsNull()).isZero();

        List<OutboxEvent> afterPublish = outboxEventRepository.findAll();
        assertThat(afterPublish).allSatisfy(row -> {
            assertThat(row.getPublishedAt()).isNotNull();
            assertThat(row.getProcessedAt()).isNotNull();
            assertThat(row.getStatus()).isEqualTo(OutboxStatus.PROCESSED);
        });

        // Verify all 5 event types arrived cleanly on Kafka topics with aggregateId key
        List<ConsumerRecord<String, DomainEvent>> consumed = pollAllFromKafka("outbox-all-5-" + UUID.randomUUID(), 6);
        assertThat(consumed.stream().map(r -> r.value().eventType()))
                .contains("ReservationCreated", "PaymentFailed", "BookingConfirmed", "BookingCancelled", "ReservationExpired");
    }

    @Test
    @DisplayName("2. Transactional rollback ensures ZERO phantom outbox_events rows when seat reservation fails")
    void shouldNotInsertOutboxRowWhenTransactionRollsBack() {
        // Pre-book seat A2 so requesting (A1 + A2) triggers SeatUnavailableException rollback
        new TransactionTemplate(transactionManager).execute(status -> {
            ShowSeat ss2 = showSeatRepository.findById(showSeatA2.getId()).orElseThrow();
            ss2.setStatus(ShowSeatStatus.BOOKED);
            showSeatRepository.saveAndFlush(ss2);
            return null;
        });

        assertThat(outboxEventRepository.count()).isZero();

        assertThatThrownBy(() -> reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatA1.getId(), showSeatA2.getId()), UUID.randomUUID().toString()),
                customerAuth
        )).isInstanceOf(SeatUnavailableException.class);

        // Transaction rolled back -> 0 rows inserted in outbox_events
        assertThat(outboxEventRepository.count()).isZero();
    }

    @Test
    @DisplayName("3. Concurrent multi-worker SKIP LOCKED poller publishes 20 rows with zero double-sends")
    void shouldPreventDoublePublishingAcrossConcurrentWorkersWithSkipLocked() throws Exception {
        // Enqueue 20 BookingConfirmed outbox events inside a DB transaction
        int totalEvents = 20;
        new TransactionTemplate(transactionManager).execute(status -> {
            for (long i = 1; i <= totalEvents; i++) {
                BookingConfirmed ev = BookingConfirmed.of(
                        5000L + i, customer.getId(), new BigDecimal("300.00"),
                        "BKG-SKIP-" + i, show.getId(), 9000L + i, "TXN-" + i);
                outboxService.enqueue("BOOKING", ev);
            }
            return null;
        });

        assertThat(outboxEventRepository.countByPublishedAtIsNull()).isEqualTo(totalEvents);

        // Configure batch size = 5 so 4 concurrent worker runs contend over 20 rows
        outboxProperties.setBatchSize(5);

        int workers = 4;
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        for (int w = 0; w < workers; w++) {
            futures.add(executor.submit(() -> {
                ready.countDown();
                startGate.await();
                int sum = 0;
                while (true) {
                    int n = outboxPublisherService.publishPendingBatch();
                    if (n == 0) {
                        break;
                    }
                    sum += n;
                }
                return sum;
            }));
        }

        ready.await(5, TimeUnit.SECONDS);
        startGate.countDown();

        int totalAcked = 0;
        for (Future<Integer> f : futures) {
            totalAcked += f.get(15, TimeUnit.SECONDS);
        }
        executor.shutdown();

        // Exactly 20 published across all workers, 0 remaining unpublished
        assertThat(totalAcked).isEqualTo(totalEvents);
        assertThat(outboxEventRepository.countByPublishedAtIsNull()).isZero();
        assertThat(outboxEventRepository.findAll()).allSatisfy(row -> {
            assertThat(row.getStatus()).isEqualTo(OutboxStatus.PROCESSED);
            assertThat(row.getPublishedAt()).isNotNull();
        });
    }

    private List<ConsumerRecord<String, DomainEvent>> pollAllFromKafka(String groupId, int minCount) {
        Map<String, Object> consumerProps = KafkaTestUtils.consumerProps(groupId, "false", embeddedKafkaBroker);
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        JsonDeserializer<DomainEvent> valueDeserializer =
                new JsonDeserializer<>(DomainEvent.class, KafkaConfig.createKafkaObjectMapper());
        valueDeserializer.addTrustedPackages("com.ticketbooking.messaging.event");
        valueDeserializer.setUseTypeHeaders(true);

        try (Consumer<String, DomainEvent> consumer = new DefaultKafkaConsumerFactory<>(
                consumerProps, new StringDeserializer(), valueDeserializer).createConsumer()) {
            consumer.subscribe(List.of(
                    KafkaTopics.RESERVATION_EVENTS,
                    KafkaTopics.BOOKING_EVENTS,
                    KafkaTopics.PAYMENT_EVENTS
            ));

            List<ConsumerRecord<String, DomainEvent>> collected = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 10_000L;
            while (collected.size() < minCount && System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, DomainEvent> records = consumer.poll(Duration.ofMillis(200));
                records.forEach(collected::add);
            }
            return collected;
        }
    }
}
