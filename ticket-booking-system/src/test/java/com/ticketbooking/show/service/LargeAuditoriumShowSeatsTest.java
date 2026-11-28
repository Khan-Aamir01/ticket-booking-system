package com.ticketbooking.show.service;

import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.show.dto.ShowSeatResponse;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.mapper.ShowMapper;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatBatchRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.ScreenType;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LargeAuditoriumShowSeatsTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private ShowRepository showRepository;

    @Mock
    private ShowSeatRepository showSeatRepository;

    @Mock
    private ScreenRepository screenRepository;

    @Mock
    private SeatRepository seatRepository;

    @Spy
    private ShowMapper showMapper = new ShowMapper();

    @Spy
    private TheatreAuthorizationService authorizationService = new TheatreAuthorizationService();

    private ShowSeatBatchRepository showSeatBatchRepository;
    private ShowService showService;

    private Screen largeScreen;
    private List<Seat> fiveHundredSeats;

    @BeforeEach
    void setUp() {
        int configuredBatchSize = 100;
        showSeatBatchRepository = new ShowSeatBatchRepository(jdbcTemplate, configuredBatchSize);

        showService = new ShowService(
                showRepository,
                showSeatRepository,
                showSeatBatchRepository,
                null, // movieRepository not needed for seat layout tests
                screenRepository,
                seatRepository,
                showMapper,
                authorizationService
        );

        Theatre theatre = Theatre.builder().name("Grand Cineplex").city("Bengaluru").isActive(true).build();
        ReflectionTestUtils.setField(theatre, "id", 10L);

        largeScreen = Screen.builder()
                .theatre(theatre)
                .name("Grand Auditorium 1")
                .totalSeats(500)
                .screenType(ScreenType.IMAX)
                .isActive(true)
                .build();
        ReflectionTestUtils.setField(largeScreen, "id", 200L);

        // Build 500 physical seats: 20 rows (A-T) x 25 seats per row
        fiveHundredSeats = new ArrayList<>(500);
        long seatIdSeq = 1L;
        for (char row = 'A'; row <= 'T'; row++) {
            String rowStr = String.valueOf(row);
            SeatType seatType;
            if (row <= 'N') {
                seatType = SeatType.REGULAR;   // Rows A to N = 14 rows * 25 = 350 seats
            } else if (row <= 'R') {
                seatType = SeatType.PREMIUM;   // Rows O to R = 4 rows * 25 = 100 seats
            } else {
                seatType = SeatType.RECLINER;  // Rows S to T = 2 rows * 25 = 50 seats
            }

            for (int num = 1; num <= 25; num++) {
                Seat seat = Seat.builder()
                        .screen(largeScreen)
                        .seatRow(rowStr)
                        .seatNumber(rowStr + num)
                        .seatType(seatType)
                        .build();
                ReflectionTestUtils.setField(seat, "id", seatIdSeq++);
                fiveHundredSeats.add(seat);
            }
        }
    }

    @Test
    @DisplayName("500-seat screen: Batch insert should chunk 500 seats into batches of configured batch size (100)")
    void shouldBatchInsert500SeatsAcrossConfiguredBatchChunks() {
        Long showId = 301L;
        Map<SeatType, BigDecimal> categoryPricing = Map.of(
                SeatType.REGULAR, new BigDecimal("200.00"),
                SeatType.PREMIUM, new BigDecimal("350.00"),
                SeatType.RECLINER, new BigDecimal("500.00")
        );
        BigDecimal basePrice = new BigDecimal("200.00");

        // Simulate JdbcTemplate chunking 500 seats into 5 chunks of 100
        when(jdbcTemplate.batchUpdate(anyString(), eq(fiveHundredSeats), eq(100), any(ParameterizedPreparedStatementSetter.class)))
                .thenAnswer(inv -> {
                    // Return 5 batches of 100 updates each
                    int[][] chunks = new int[5][100];
                    for (int i = 0; i < 5; i++) {
                        for (int j = 0; j < 100; j++) {
                            chunks[i][j] = 1;
                        }
                    }
                    return chunks;
                });

        int inserted = showSeatBatchRepository.batchInsertShowSeats(showId, fiveHundredSeats, categoryPricing, basePrice);

        assertThat(inserted).isEqualTo(500);
        assertThat(showSeatBatchRepository.getBatchSize()).isEqualTo(100);

        verify(jdbcTemplate, times(1)).batchUpdate(
                anyString(),
                eq(fiveHundredSeats),
                eq(100),
                any(ParameterizedPreparedStatementSetter.class)
        );
    }

    @Test
    @DisplayName("500-seat screen: Single query fetch (no N+1), treat expired HELD seats as AVAILABLE")
    void shouldFetch500SeatsInSingleQueryAndTreatExpiredHeldSeatsAsAvailable() {
        Long showId = 301L;
        when(showRepository.existsById(showId)).thenReturn(true);

        Instant now = Instant.now();
        Instant expiredHoldTime = now.minus(10, ChronoUnit.MINUTES); // Expired hold
        Instant activeHoldTime = now.plus(10, ChronoUnit.MINUTES);   // Active hold

        // Generate 500 ShowSeat entities for the 500 physical seats
        List<ShowSeat> showSeats = new ArrayList<>(500);
        long showSeatIdSeq = 1000L;

        // Partition 500 seats:
        // Seats 0-9 (10 seats): HELD with expired hold_expires_at -> Should be treated as AVAILABLE
        // Seats 10-19 (10 seats): HELD with active hold_expires_at -> Should remain HELD
        // Seats 20-39 (20 seats): BOOKED -> Should remain BOOKED
        // Seats 40-499 (460 seats): AVAILABLE -> Should remain AVAILABLE
        for (int i = 0; i < fiveHundredSeats.size(); i++) {
            Seat seat = fiveHundredSeats.get(i);
            ShowSeatStatus status;
            Instant holdExpiresAt = null;

            if (i < 10) {
                status = ShowSeatStatus.HELD;
                holdExpiresAt = expiredHoldTime;
            } else if (i < 20) {
                status = ShowSeatStatus.HELD;
                holdExpiresAt = activeHoldTime;
            } else if (i < 40) {
                status = ShowSeatStatus.BOOKED;
            } else {
                status = ShowSeatStatus.AVAILABLE;
            }

            BigDecimal price = switch (seat.getSeatType()) {
                case REGULAR -> new BigDecimal("200.00");
                case PREMIUM -> new BigDecimal("350.00");
                case RECLINER -> new BigDecimal("500.00");
                default -> new BigDecimal("200.00");
            };

            ShowSeat ss = ShowSeat.builder()
                    .seat(seat)
                    .price(price)
                    .status(status)
                    .holdExpiresAt(holdExpiresAt)
                    .build();
            ReflectionTestUtils.setField(ss, "id", showSeatIdSeq++);
            showSeats.add(ss);
        }

        // Single query fetch returning all 500 seats (simulating JOIN FETCH ss.seat)
        when(showSeatRepository.findByShowIdWithSeats(showId)).thenReturn(showSeats);

        List<ShowSeatResponse> responses = showService.getShowSeats(showId);

        // 1. Verify exactly 500 seats returned
        assertThat(responses).hasSize(500);

        // 2. Verify single query invocation (NO N+1)
        verify(showSeatRepository, times(1)).findByShowIdWithSeats(showId);

        // 3. Count status distribution
        long availableCount = responses.stream().filter(r -> r.status() == ShowSeatStatus.AVAILABLE).count();
        long heldCount = responses.stream().filter(r -> r.status() == ShowSeatStatus.HELD).count();
        long bookedCount = responses.stream().filter(r -> r.status() == ShowSeatStatus.BOOKED).count();

        // Expired held seats (10) were evaluated as AVAILABLE:
        // Total AVAILABLE = 460 (originally AVAILABLE) + 10 (expired HELD) = 470
        assertThat(availableCount).isEqualTo(470);
        // Active HELD = 10
        assertThat(heldCount).isEqualTo(10);
        // BOOKED = 20
        assertThat(bookedCount).isEqualTo(20);

        // 4. Verify category distributions
        long regularCount = responses.stream().filter(r -> r.category() == SeatType.REGULAR).count();
        long premiumCount = responses.stream().filter(r -> r.category() == SeatType.PREMIUM).count();
        long reclinerCount = responses.stream().filter(r -> r.category() == SeatType.RECLINER).count();
        assertThat(regularCount).isEqualTo(350);
        assertThat(premiumCount).isEqualTo(100);
        assertThat(reclinerCount).isEqualTo(50);

        // 5. Verify first expired seat (A1) is treated as AVAILABLE
        ShowSeatResponse firstSeat = responses.get(0);
        assertThat(firstSeat.seatNumber()).isEqualTo("A1");
        assertThat(firstSeat.seatRow()).isEqualTo("A");
        assertThat(firstSeat.category()).isEqualTo(SeatType.REGULAR);
        assertThat(firstSeat.price()).isEqualByComparingTo(new BigDecimal("200.00"));
        assertThat(firstSeat.status()).isEqualTo(ShowSeatStatus.AVAILABLE);

        // 6. Verify active held seat (A11) is HELD
        ShowSeatResponse activeHeldSeat = responses.get(10);
        assertThat(activeHeldSeat.seatNumber()).isEqualTo("A11");
        assertThat(activeHeldSeat.status()).isEqualTo(ShowSeatStatus.HELD);

        // 7. Verify booked seat (A21) is BOOKED
        ShowSeatResponse bookedSeat = responses.get(20);
        assertThat(bookedSeat.seatNumber()).isEqualTo("A21");
        assertThat(bookedSeat.status()).isEqualTo(ShowSeatStatus.BOOKED);
    }
}
