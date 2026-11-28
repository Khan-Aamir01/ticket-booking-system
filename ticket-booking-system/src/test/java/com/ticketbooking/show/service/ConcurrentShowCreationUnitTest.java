package com.ticketbooking.show.service;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.show.dto.CreateShowRequest;
import com.ticketbooking.show.dto.ShowResponse;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.mapper.ShowMapper;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatBatchRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.service.TheatreAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConcurrentShowCreationUnitTest {

    @Mock
    private ShowRepository showRepository;

    @Mock
    private ShowSeatRepository showSeatRepository;

    @Mock
    private ShowSeatBatchRepository showSeatBatchRepository;

    @Mock
    private MovieRepository movieRepository;

    @Mock
    private ScreenRepository screenRepository;

    @Mock
    private SeatRepository seatRepository;

    @Spy
    private ShowMapper showMapper = new ShowMapper();

    @Spy
    private TheatreAuthorizationService authorizationService = new TheatreAuthorizationService();

    private ShowService showService;

    private Movie testMovie;
    private Screen testScreen;
    private Authentication adminAuth;

    @BeforeEach
    void setUp() {
        showService = new ShowService(
                showRepository,
                showSeatRepository,
                showSeatBatchRepository,
                movieRepository,
                screenRepository,
                seatRepository,
                showMapper,
                authorizationService
        );

        testMovie = Movie.builder().title("Dune").durationMinutes(155).isActive(true).build();
        ReflectionTestUtils.setField(testMovie, "id", 1L);

        Theatre theatre = Theatre.builder().name("PVR").city("Delhi").isActive(true).build();
        testScreen = Screen.builder().theatre(theatre).name("Audi 1").totalSeats(100).isActive(true).build();
        ReflectionTestUtils.setField(testScreen, "id", 10L);

        adminAuth = new UsernamePasswordAuthenticationToken(
                "admin@system.com",
                "password",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
    }

    @Test
    @DisplayName("Concurrent creation test: Screen locking prevents race condition; exactly one succeeds and one fails with 409")
    void shouldSafelyHandleConcurrentOverlappingShowCreation() throws InterruptedException, ExecutionException {
        Instant startTime = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES);

        CreateShowRequest request1 = new CreateShowRequest(
                1L, 10L, startTime, null, 20, new BigDecimal("200.00"), null, "UTC"
        );
        CreateShowRequest request2 = new CreateShowRequest(
                1L, 10L, startTime.plus(30, ChronoUnit.MINUTES), null, 20, new BigDecimal("220.00"), null, "UTC"
        );

        when(movieRepository.findByIdAndIsActiveTrue(1L)).thenReturn(Optional.of(testMovie));

        // Simulate database exclusive row lock behavior on screen row
        ReentrantLock screenPessimisticLock = new ReentrantLock(true);
        AtomicBoolean hasExistingShowCommitted = new AtomicBoolean(false);

        when(screenRepository.findByIdWithLock(10L)).thenAnswer(inv -> {
            screenPessimisticLock.lock();
            return Optional.of(testScreen);
        });

        when(showRepository.hasOverlappingShows(eq(10L), eq(ShowStatus.SCHEDULED), any(), any()))
                .thenAnswer(inv -> hasExistingShowCommitted.get());

        when(showRepository.save(any(Show.class))).thenAnswer(inv -> {
            Show s = inv.getArgument(0);
            ReflectionTestUtils.setField(s, "id", 101L);
            hasExistingShowCommitted.set(true); // Show committed into database
            return s;
        });

        when(seatRepository.findByScreenIdOrderBySeatRowAscSeatNumberAsc(10L))
                .thenReturn(Collections.emptyList());

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<Object>> results = new ArrayList<>();

        results.add(executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                return showService.createShow(request1, adminAuth);
            } finally {
                if (screenPessimisticLock.isHeldByCurrentThread()) {
                    screenPessimisticLock.unlock();
                }
            }
        }));

        results.add(executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                return showService.createShow(request2, adminAuth);
            } finally {
                if (screenPessimisticLock.isHeldByCurrentThread()) {
                    screenPessimisticLock.unlock();
                }
            }
        }));

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Fire both concurrent requests simultaneously

        int successCount = 0;
        int conflictCount = 0;

        for (Future<Object> future : results) {
            try {
                Object res = future.get();
                if (res instanceof ShowResponse) {
                    successCount++;
                }
            } catch (ExecutionException e) {
                if (e.getCause() instanceof InvalidStateException) {
                    conflictCount++;
                } else {
                    throw e;
                }
            }
        }

        executor.shutdown();

        // Exactly one show was scheduled; the overlapping show was cleanly blocked with 409
        assertThat(successCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(1);
    }
}
