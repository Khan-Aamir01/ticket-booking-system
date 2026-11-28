package com.ticketbooking.show.repository;

import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.entity.ShowSeatStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * High-performance JDBC batch insertion repository for show_seats.
 * Uses PreparedStatement batching with configurable batch size to avoid the N-roundtrip
 * penalty of JPA GenerationType.IDENTITY during large auditorium seat generation.
 */
@Repository
@Slf4j
public class ShowSeatBatchRepository {

    private final JdbcTemplate jdbcTemplate;
    private final int batchSize;

    public ShowSeatBatchRepository(
            JdbcTemplate jdbcTemplate,
            @Value("${app.show-seat.batch-size:100}") int batchSize) {
        this.jdbcTemplate = jdbcTemplate;
        this.batchSize = batchSize;
    }

    public int getBatchSize() {
        return batchSize;
    }

    /**
     * Executes parameterized batch inserts for all seats on a screen for a scheduled show.
     *
     * @param showId          the generated show ID
     * @param seats           the screen's physical seats
     * @param categoryPricing category-specific pricing map
     * @param basePrice       fallback base price
     * @return the total number of show_seat rows inserted
     */
    @Transactional
    public int batchInsertShowSeats(Long showId, List<Seat> seats, Map<SeatType, BigDecimal> categoryPricing, BigDecimal basePrice) {
        if (seats == null || seats.isEmpty()) {
            return 0;
        }

        String sql = """
            INSERT INTO show_seats (
                show_id, seat_id, price, status, version, created_at, updated_at
            ) VALUES (
                ?, ?, ?, ?, 0, SYS_EXTRACT_UTC(SYSTIMESTAMP), SYS_EXTRACT_UTC(SYSTIMESTAMP)
            )
        """;

        int[][] updateCounts = jdbcTemplate.batchUpdate(
                sql,
                seats,
                batchSize,
                (ps, seat) -> {
                    BigDecimal price = (categoryPricing != null)
                            ? categoryPricing.getOrDefault(seat.getSeatType(), basePrice)
                            : basePrice;
                    ps.setLong(1, showId);
                    ps.setLong(2, seat.getId());
                    ps.setBigDecimal(3, price);
                    ps.setString(4, ShowSeatStatus.AVAILABLE.name());
                }
        );

        log.info("Batch inserted {} show_seats for show ID {} across {} batch chunk(s) (batch size: {})",
                seats.size(), showId, updateCounts.length, batchSize);
        return seats.size();
    }
}
