package com.ticketbooking.messaging;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.messaging.config.KafkaTopics;
import com.ticketbooking.messaging.event.BookingConfirmed;
import com.ticketbooking.messaging.event.DomainEvent;
import com.ticketbooking.messaging.notification.NotificationProcessingService;
import com.ticketbooking.messaging.notification.NotificationSender;
import com.ticketbooking.messaging.notification.ProcessedEvent;
import com.ticketbooking.messaging.notification.ProcessedEventRepository;
import com.ticketbooking.messaging.outbox.OutboxEvent;
import com.ticketbooking.messaging.outbox.OutboxEventRepository;
import com.ticketbooking.messaging.outbox.OutboxProperties;
import com.ticketbooking.messaging.outbox.OutboxPublisherService;
import com.ticketbooking.messaging.outbox.OutboxStatus;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.gateway.MockPaymentGateway;
import com.ticketbooking.payment.service.PaymentService;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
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
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

@Slf4j
@Tag("integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "outbox.publisher.enabled=false",
        "outbox.publisher.send-timeout-seconds=2",
        "outbox.publisher.max-retries=5",
        "kafka.producer.max-block-ms=2000",
        "kafka.producer.request-timeout-ms=1500",
        "kafka.producer.delivery-timeout-ms=2500",
        "notification.consumer.retry.initial-interval-ms=50",
        "notification.consumer.retry.multiplier=2.0",
        "notification.consumer.retry.max-interval-ms=200",
        "notification.consumer.retry.max-retries=2"
})
@DisplayName("Task 25: Testcontainers Kafka Resilience, Crash Redelivery, DLT & 10k Consumer Lag Tests")
class KafkaOutboxResilienceTestcontainersTest extends AbstractIntegrationTest {

    private static final int KAFKA_HOST_PORT = findFreePort();
    private static final String KAFKA_BOOTSTRAP_SERVERS = "localhost:" + KAFKA_HOST_PORT;
    private static final String NOTIFICATION_GROUP_ID = "notification-consumer-group";

    private static final GenericContainer<?> KAFKA_CONTAINER;

    static {
        KAFKA_CONTAINER = new GenericContainer<>("confluentinc/cp-kafka:7.7.0")
                .withExposedPorts(9092)
                .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindPort(KAFKA_HOST_PORT), new ExposedPort(9092))
                ))
                .withEnv("KAFKA_NODE_ID", "1")
                .withEnv("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP",
                        "CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT,PLAINTEXT_HOST:PLAINTEXT")
                .withEnv("KAFKA_ADVERTISED_LISTENERS",
                        "PLAINTEXT://localhost:29092,PLAINTEXT_HOST://" + KAFKA_BOOTSTRAP_SERVERS)
                .withEnv("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", "1")
                .withEnv("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0")
                .withEnv("KAFKA_TRANSACTION_STATE_LOG_MIN_ISR", "1")
                .withEnv("KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR", "1")
                .withEnv("KAFKA_PROCESS_ROLES", "broker,controller")
                .withEnv("KAFKA_CONTROLLER_QUORUM_VOTERS", "1@localhost:29093")
                .withEnv("KAFKA_LISTENERS",
                        "PLAINTEXT://0.0.0.0:29092,CONTROLLER://0.0.0.0:29093,PLAINTEXT_HOST://0.0.0.0:9092")
                .withEnv("KAFKA_INTER_BROKER_LISTENER_NAME", "PLAINTEXT")
                .withEnv("KAFKA_CONTROLLER_LISTENER_NAMES", "CONTROLLER")
                .withEnv("KAFKA_LOG_DIRS", "/tmp/kraft-combined-logs")
                .withEnv("CLUSTER_ID", "MkU3OEVBNTcwNTJENDM2Qk")
                .waitingFor(Wait.forLogMessage(".*Kafka Server started.*", 1)
                        .withStartupTimeout(Duration.ofSeconds(90)));
        KAFKA_CONTAINER.start();
    }

    @DynamicPropertySource
    static void configureKafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", () -> KAFKA_BOOTSTRAP_SERVERS);
    }

    private static int findFreePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to allocate free host port for Testcontainers Kafka", ex);
        }
    }

    @Autowired private UserRepository userRepository;
    @Autowired private TheatreRepository theatreRepository;
    @Autowired private ScreenRepository screenRepository;
    @Autowired private SeatRepository seatRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private ShowRepository showRepository;
    @Autowired private ShowSeatRepository showSeatRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private ReservationService reservationService;
    @Autowired private BookingService bookingService;
    @Autowired private PaymentService paymentService;
    @Autowired private MockPaymentGateway mockPaymentGateway;
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private OutboxProperties outboxProperties;
    @Autowired private OutboxPublisherService outboxPublisherService;
    @Autowired private ProcessedEventRepository processedEventRepository;
    @Autowired private KafkaTemplate<String, DomainEvent> kafkaTemplate;
    @Autowired private KafkaListenerEndpointRegistry listenerEndpointRegistry;

    @SpyBean private NotificationSender notificationSender;
    @SpyBean private NotificationProcessingService notificationProcessingService;

    private User customer;
    private UsernamePasswordAuthenticationToken customerAuth;
    private Show show;
    private ShowSeat showSeatA1;
    private ShowSeat showSeatA2;

    @BeforeEach
    void setUp() {
        ensureKafkaRunning();
        reset(notificationSender, notificationProcessingService);
        mockPaymentGateway.reset();
        outboxProperties.setBatchSize(50);

        MessageListenerContainer container = getNotificationContainer();
        if (!container.isRunning()) {
            container.start();
        }
        ContainerTestUtils.waitForAssignment(container, 9);

        customer = userRepository.save(User.builder()
                .email("tc_resilience_" + UUID.randomUUID() + "@mail.com")
                .fullName("Resilience Customer")
                .passwordHash("hashed")
                .role(UserRole.CUSTOMER)
                .build());
        customerAuth = new UsernamePasswordAuthenticationToken(customer.getEmail(), null, List.of());

        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("IMAX Resilience " + UUID.randomUUID())
                .city("Bengaluru")
                .address("Indiranagar")
                .build());
        Screen screen = screenRepository.save(Screen.builder()
                .name("Screen 1").theatre(theatre).totalSeats(10).build());
        Seat seat1 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build());
        Seat seat2 = seatRepository.save(Seat.builder()
                .screen(screen).seatRow("A").seatNumber("A2").seatType(SeatType.REGULAR).build());
        Movie movie = movieRepository.save(Movie.builder()
                .title("Inception")
                .description("Sci-Fi")
                .durationMinutes(148)
                .language("English")
                .releaseDate(LocalDate.of(2010, 7, 16))
                .genre("Sci-Fi")
                .build());
        show = showRepository.save(Show.builder()
                .movie(movie).screen(screen)
                .showTime(Instant.now().plus(3, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(6, ChronoUnit.HOURS))
                .basePrice(BigDecimal.valueOf(350.00))
                .availableSeats(2)
                .status(ShowStatus.SCHEDULED)
                .build());
        showSeatA1 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(seat1).price(BigDecimal.valueOf(350.00)).status(ShowSeatStatus.AVAILABLE).build());
        showSeatA2 = showSeatRepository.save(ShowSeat.builder()
                .show(show).seat(seat2).price(BigDecimal.valueOf(350.00)).status(ShowSeatStatus.AVAILABLE).build());
    }

    @AfterEach
    void tearDown() {
        reset(notificationSender, notificationProcessingService);
        mockPaymentGateway.reset();
        ensureKafkaRunning();
        MessageListenerContainer container = getNotificationContainer();
        if (!container.isRunning()) {
            container.start();
        }
    }

    @Test
    @Order(1)
    @DisplayName("1. Kafka available: booking confirmation writes outbox, publishes to Kafka, and consumer processes notification")
    void shouldDeliverEventEndToEndWhenKafkaIsAvailable() {
        Long bookingId = reserveBookAndConfirm(showSeatA1.getId());

        int published = outboxPublisherService.publishPendingBatch();
        assertThat(published).isEqualTo(2); // ReservationCreated + BookingConfirmed
        assertThat(outboxEventRepository.countByPublishedAtIsNull()).isZero();

        List<OutboxEvent> outboxRows = outboxEventRepository.findAll();
        assertThat(outboxRows).allSatisfy(row -> {
            assertThat(row.getStatus()).isEqualTo(OutboxStatus.PROCESSED);
            assertThat(row.getPublishedAt()).isNotNull();
        });

        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> {
                    assertThat(processedEventRepository.count()).isEqualTo(2);
                    assertThat(processedEventRepository.findAll())
                            .extracting(ProcessedEvent::getEventType)
                            .containsExactlyInAnyOrder("ReservationCreated", "BookingConfirmed");
                });

        verify(notificationSender, times(2)).sendNotification(any(DomainEvent.class));
        assertThat(bookingRepository.findById(bookingId).orElseThrow().getStatus())
                .isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    @Order(2)
    @DisplayName("2 & 3. Kafka stopped: booking still succeeds & events stay in outbox; Kafka restarted: pending events publish & deliver")
    void shouldSucceedBookingWhileKafkaStoppedAndPublishPendingEventsAfterRestart() {
        stopKafkaBroker();
        try {
            // While Kafka container is completely stopped, booking + payment flow must still succeed
            Long bookingId = reserveBookAndConfirm(showSeatA1.getId());

            Booking confirmedBooking = bookingRepository.findById(bookingId).orElseThrow();
            assertThat(confirmedBooking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(showSeatRepository.findById(showSeatA1.getId()).orElseThrow().getStatus())
                    .isEqualTo(ShowSeatStatus.BOOKED);

            // Events remain unpublished in outbox_events
            List<OutboxEvent> pendingBeforeSweep = outboxEventRepository.findAll();
            assertThat(pendingBeforeSweep).hasSize(2);
            assertThat(pendingBeforeSweep).allSatisfy(row -> {
                assertThat(row.getPublishedAt()).isNull();
                assertThat(row.getStatus()).isEqualTo(OutboxStatus.PENDING);
            });

            // Outbox publisher attempt while Kafka is stopped fails safely, leaving published_at=NULL
            int publishedWhileDown = outboxPublisherService.publishPendingBatch();
            assertThat(publishedWhileDown).isZero();
            assertThat(outboxEventRepository.countByPublishedAtIsNull()).isEqualTo(2);
            assertThat(outboxEventRepository.findAll()).allSatisfy(row -> {
                assertThat(row.getPublishedAt()).isNull();
                assertThat(row.getStatus()).isEqualTo(OutboxStatus.PENDING);
                assertThat(row.getRetryCount()).isEqualTo(1);
            });
            assertThat(processedEventRepository.count()).isZero();
        } finally {
            // Restart the exact same Kafka container -> broker comes back on same host port
            ensureKafkaRunning();
        }

        // Wait for consumer container to reconnect after broker restart, then drain pending outbox rows
        ContainerTestUtils.waitForAssignment(getNotificationContainer(), 9);
        int publishedAfterRestart = outboxPublisherService.publishPendingBatch();
        assertThat(publishedAfterRestart).isEqualTo(2);
        assertThat(outboxEventRepository.countByPublishedAtIsNull()).isZero();
        assertThat(outboxEventRepository.findAll()).allSatisfy(row -> {
            assertThat(row.getPublishedAt()).isNotNull();
            assertThat(row.getStatus()).isEqualTo(OutboxStatus.PROCESSED);
        });

        Awaitility.await()
                .atMost(20, TimeUnit.SECONDS)
                .untilAsserted(() -> {
                    assertThat(processedEventRepository.count()).isEqualTo(2);
                    assertThat(processedEventRepository.findAll())
                            .extracting(ProcessedEvent::getEventType)
                            .containsExactlyInAnyOrder("ReservationCreated", "BookingConfirmed");
                });
    }

    @Test
    @Order(3)
    @DisplayName("4. Duplicate event causes zero duplicate notifications and stores 1 processed_events row")
    void shouldSkipDuplicateEventWithNoDuplicateSideEffects() throws Exception {
        BookingConfirmed duplicateEvent = BookingConfirmed.of(
                8101L, customer.getId(), new BigDecimal("350.00"), "BKG-TC-DUP", show.getId(), 7101L, "TXN-TC-DUP");

        kafkaTemplate.send(KafkaTopics.BOOKING_EVENTS, duplicateEvent.aggregateId(), duplicateEvent)
                .get(10, TimeUnit.SECONDS);
        kafkaTemplate.send(KafkaTopics.BOOKING_EVENTS, duplicateEvent.aggregateId(), duplicateEvent)
                .get(10, TimeUnit.SECONDS);

        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() ->
                        assertThat(processedEventRepository.existsByEventId(duplicateEvent.eventId().toString()))
                                .isTrue());

        Thread.sleep(500);
        assertThat(processedEventRepository.count()).isEqualTo(1);
        verify(notificationSender, times(1)).sendNotification(
                argThat(e -> e != null && e.eventId().equals(duplicateEvent.eventId())));
    }

    @Test
    @Order(4)
    @DisplayName("5. Consumer crash after DB commit before manual offset commit triggers redelivery without duplicate notification")
    void shouldRedeliverAfterConsumerCrashBeforeOffsetCommitWithoutDuplicateSideEffect() throws Exception {
        BookingConfirmed crashEvent = BookingConfirmed.of(
                8201L, customer.getId(), new BigDecimal("700.00"), "BKG-CRASH-1", show.getId(), 7201L, "TXN-CRASH-1");

        // Simulate crash AFTER NotificationProcessingService commits processed_events + notification
        // (via TransactionSynchronization.afterCommit), BEFORE NotificationConsumer calls acknowledgment.acknowledge().
        AtomicInteger deliveryCount = new AtomicInteger(0);
        doAnswer(invocation -> {
            if (deliveryCount.incrementAndGet() == 1 && TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        throw new RuntimeException("Simulated consumer crash after DB commit before manual offset commit");
                    }
                });
            }
            return invocation.callRealMethod();
        }).when(notificationProcessingService).processEvent(
                argThat(e -> e != null && e.eventId().equals(crashEvent.eventId())),
                anyString(), anyString(), anyInt(), anyLong());

        kafkaTemplate.send(KafkaTopics.BOOKING_EVENTS, crashEvent.aggregateId(), crashEvent)
                .get(10, TimeUnit.SECONDS);

        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> {
                    // Attempt 1 committed DB and crashed before ack(); attempt 2 redelivered, skipped duplicate, and committed offset
                    assertThat(deliveryCount.get()).isGreaterThanOrEqualTo(2);
                    assertThat(processedEventRepository.existsByEventId(crashEvent.eventId().toString())).isTrue();
                });

        // Side-effect occurred EXACTLY ONCE despite crash + redelivery!
        verify(notificationSender, times(1)).sendNotification(
                argThat(e -> e != null && e.eventId().equals(crashEvent.eventId())));
        assertThat(processedEventRepository.count()).isEqualTo(1);

        // Healthy follow-up message confirms offset moved past crashEvent
        BookingConfirmed followUp = BookingConfirmed.of(
                8202L, customer.getId(), new BigDecimal("350.00"), "BKG-POST-CRASH", show.getId(), 7202L, "TXN-OK");
        kafkaTemplate.send(KafkaTopics.BOOKING_EVENTS, followUp.aggregateId(), followUp)
                .get(10, TimeUnit.SECONDS);

        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() ->
                        assertThat(processedEventRepository.existsByEventId(followUp.eventId().toString())).isTrue());
    }

    @Test
    @Order(5)
    @DisplayName("6. Invalid payload fails deserialization and lands in Dead-Letter Topic (*.DLT)")
    void shouldRouteInvalidPayloadToDeadLetterTopic() throws Exception {
        String corruptJson = "{invalid-json-payload-missing-quotes";
        String key = "poison-tc-1";

        Map<String, Object> rawProps = new HashMap<>();
        rawProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA_BOOTSTRAP_SERVERS);
        rawProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        rawProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        KafkaTemplate<String, String> rawTemplate = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(rawProps));

        rawTemplate.send(KafkaTopics.BOOKING_EVENTS, key, corruptJson).get(10, TimeUnit.SECONDS);

        String dltGroup = "tc-dlt-check-" + UUID.randomUUID();
        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> {
                    List<ConsumerRecord<String, byte[]>> dlt = pollDlt(
                            KafkaTopics.BOOKING_EVENTS_DLT, dltGroup, Duration.ofMillis(500));
                    assertThat(dlt).anySatisfy(rec -> {
                        assertThat(rec.key()).isEqualTo(key);
                        assertThat(new String(rec.value(), StandardCharsets.UTF_8)).isEqualTo(corruptJson);
                        assertThat(rec.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
                    });
                });

        assertThat(processedEventRepository.count()).isZero();
    }

    @Test
    @Order(6)
    @DisplayName("7. High-volume run (10,000 events) exhibits observable consumer lag draining from 10,000 down to 0")
    void shouldObserveConsumerLagDrainAcrossTenThousandEvents() throws Exception {
        int totalEvents = 10_000;
        MessageListenerContainer container = getNotificationContainer();

        List<TopicPartition> bookingPartitions = List.of(
                new TopicPartition(KafkaTopics.BOOKING_EVENTS, 0),
                new TopicPartition(KafkaTopics.BOOKING_EVENTS, 1),
                new TopicPartition(KafkaTopics.BOOKING_EVENTS, 2)
        );

        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA_BOOTSTRAP_SERVERS))) {

            // Ensure prior tests' offsets are fully committed before pausing the consumer
            Awaitility.await()
                    .atMost(10, TimeUnit.SECONDS)
                    .until(() -> computeTotalLag(admin, NOTIFICATION_GROUP_ID, bookingPartitions) == 0L);

            // Stop listener container cleanly so committed offsets stay frozen at baseline while burst arrives
            container.stop();

            // Snapshot baseline committed offsets before burst
            Map<TopicPartition, Long> baselineEndOffsets = fetchEndOffsets(admin, bookingPartitions);
            log.info("[LAG-BASELINE] booking-events endOffsets={}", baselineEndOffsets);

            // Publish 10,000 events in pipelined batches across 3 partitions (key = bookingId)
            List<CompletableFuture<SendResult<String, DomainEvent>>> batch = new ArrayList<>(1000);
            for (int i = 1; i <= totalEvents; i++) {
                BookingConfirmed ev = BookingConfirmed.of(
                        100_000L + i,
                        null,
                        new BigDecimal("350.00"),
                        "BKG-HV-" + i,
                        show.getId(),
                        200_000L + i,
                        "TXN-HV-" + i
                );
                batch.add(kafkaTemplate.send(KafkaTopics.BOOKING_EVENTS, ev.aggregateId(), ev));
                if (batch.size() == 1000 || i == totalEvents) {
                    CompletableFuture.allOf(batch.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
                    batch.clear();
                }
            }

            long peakLag = computeTotalLag(admin, NOTIFICATION_GROUP_ID, bookingPartitions);
            log.info("[CONSUMER-LAG-PEAK] group={}, totalLag={} across 3 partitions (expected ~{})",
                    NOTIFICATION_GROUP_ID, peakLag, totalEvents);
            assertThat(peakLag).isEqualTo(totalEvents);

            // Start consumer and observe consumer lag draining smoothly down to 0
            container.start();
            ContainerTestUtils.waitForAssignment(container, 9);

            long startedAt = System.currentTimeMillis();
            List<Long> observedLagSamples = new ArrayList<>();
            observedLagSamples.add(peakLag);

            long deadline = startedAt + 180_000L;
            long currentLag = peakLag;
            while (System.currentTimeMillis() < deadline) {
                currentLag = computeTotalLag(admin, NOTIFICATION_GROUP_ID, bookingPartitions);
                long processedSoFar = processedEventRepository.count();
                observedLagSamples.add(currentLag);
                log.info("[CONSUMER-LAG-SAMPLE] elapsedMs={}, totalLag={}, processedCount={}/{}",
                        System.currentTimeMillis() - startedAt, currentLag, processedSoFar, totalEvents);
                if (currentLag == 0 && processedSoFar >= totalEvents) {
                    break;
                }
                Thread.sleep(500);
            }

            assertThat(currentLag).isZero();
            assertThat(processedEventRepository.count()).isEqualTo(totalEvents);
            assertThat(observedLagSamples.get(0)).isEqualTo(totalEvents);
            assertThat(observedLagSamples.get(observedLagSamples.size() - 1)).isZero();
            log.info("[CONSUMER-LAG-COMPLETE] Drained {} events in {} ms; lag trajectory={}",
                    totalEvents, System.currentTimeMillis() - startedAt, observedLagSamples);
        }
    }

    private Long reserveBookAndConfirm(Long showSeatId) {
        ReservationResponse res = reservationService.createReservation(
                new CreateReservationRequest(show.getId(), List.of(showSeatId), UUID.randomUUID().toString()),
                customerAuth
        );
        var booking = bookingService.createBooking(
                new CreateBookingRequest(res.id(), UUID.randomUUID().toString()),
                customerAuth
        );
        mockPaymentGateway.configure(MockPaymentGateway.SimulationMode.SUCCESS, 0, false, null);
        paymentService.initiatePayment(
                new InitiatePaymentRequest(booking.id(), PaymentMethod.CARD, UUID.randomUUID().toString(), "INR"),
                customerAuth
        );
        return booking.id();
    }

    private MessageListenerContainer getNotificationContainer() {
        MessageListenerContainer container =
                listenerEndpointRegistry.getListenerContainer("notificationConsumerListener");
        assertThat(container).isNotNull();
        return container;
    }

    private void stopKafkaBroker() {
        DockerClient dockerClient = DockerClientFactory.instance().client();
        Boolean running = dockerClient.inspectContainerCmd(KAFKA_CONTAINER.getContainerId()).exec()
                .getState().getRunning();
        if (Boolean.TRUE.equals(running)) {
            log.info("Stopping Testcontainers Kafka container {} to simulate broker outage...",
                    KAFKA_CONTAINER.getContainerId());
            dockerClient.stopContainerCmd(KAFKA_CONTAINER.getContainerId()).withTimeout(5).exec();
        }
    }

    private void ensureKafkaRunning() {
        DockerClient dockerClient = DockerClientFactory.instance().client();
        Boolean running = dockerClient.inspectContainerCmd(KAFKA_CONTAINER.getContainerId()).exec()
                .getState().getRunning();
        if (!Boolean.TRUE.equals(running)) {
            log.info("Restarting Testcontainers Kafka container {} on port {}...",
                    KAFKA_CONTAINER.getContainerId(), KAFKA_HOST_PORT);
            dockerClient.startContainerCmd(KAFKA_CONTAINER.getContainerId()).exec();
        }
        waitForKafkaBrokerReady();
    }

    private void waitForKafkaBrokerReady() {
        Awaitility.await()
                .atMost(60, TimeUnit.SECONDS)
                .pollInterval(Duration.ofMillis(500))
                .until(() -> {
                    try (AdminClient admin = AdminClient.create(Map.of(
                            AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA_BOOTSTRAP_SERVERS,
                            AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 2000,
                            AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 2000))) {
                        admin.describeCluster().nodes().get(2, TimeUnit.SECONDS);
                        // Ensure topics exist with 3 partitions after restart if needed
                        Set<String> existing = admin.listTopics().names().get(2, TimeUnit.SECONDS);
                        List<NewTopic> missing = new ArrayList<>();
                        for (String t : List.of(
                                KafkaTopics.RESERVATION_EVENTS,
                                KafkaTopics.BOOKING_EVENTS,
                                KafkaTopics.PAYMENT_EVENTS,
                                KafkaTopics.RESERVATION_EVENTS_DLT,
                                KafkaTopics.BOOKING_EVENTS_DLT,
                                KafkaTopics.PAYMENT_EVENTS_DLT)) {
                            if (!existing.contains(t)) {
                                missing.add(new NewTopic(t, KafkaTopics.DEFAULT_PARTITIONS, KafkaTopics.DEFAULT_REPLICAS));
                            }
                        }
                        if (!missing.isEmpty()) {
                            admin.createTopics(missing).all().get(5, TimeUnit.SECONDS);
                        }
                        return true;
                    } catch (Exception ex) {
                        return false;
                    }
                });
    }

    private Map<TopicPartition, Long> fetchEndOffsets(AdminClient admin, List<TopicPartition> partitions) throws Exception {
        Map<TopicPartition, OffsetSpec> request = new HashMap<>();
        for (TopicPartition tp : partitions) {
            request.put(tp, OffsetSpec.latest());
        }
        Map<TopicPartition, Long> result = new HashMap<>();
        admin.listOffsets(request).all().get(10, TimeUnit.SECONDS)
                .forEach((tp, info) -> result.put(tp, info.offset()));
        return result;
    }

    private long computeTotalLag(
            AdminClient admin,
            String groupId,
            List<TopicPartition> partitions
    ) throws Exception {
        Map<TopicPartition, Long> endOffsets = fetchEndOffsets(admin, partitions);
        Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(groupId)
                .partitionsToOffsetAndMetadata()
                .get(10, TimeUnit.SECONDS);

        long totalLag = 0L;
        for (TopicPartition tp : partitions) {
            long end = endOffsets.getOrDefault(tp, 0L);
            OffsetAndMetadata meta = committed.get(tp);
            long commitOffset = meta != null ? meta.offset() : 0L;
            totalLag += Math.max(0L, end - commitOffset);
        }
        return totalLag;
    }

    private List<ConsumerRecord<String, byte[]>> pollDlt(String dltTopic, String groupId, Duration maxWait) {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA_BOOTSTRAP_SERVERS);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "true");
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (Consumer<String, byte[]> consumer = new DefaultKafkaConsumerFactory<>(
                props, new StringDeserializer(), new ByteArrayDeserializer()).createConsumer()) {
            consumer.subscribe(List.of(dltTopic));
            List<ConsumerRecord<String, byte[]>> collected = new ArrayList<>();
            long deadline = System.currentTimeMillis() + maxWait.toMillis();
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, byte[]> records = consumer.poll(Duration.ofMillis(100));
                records.forEach(collected::add);
                if (!collected.isEmpty()) {
                    break;
                }
            }
            return collected;
        }
    }
}
