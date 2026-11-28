package com.ticketbooking.show.dto;

import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.entity.ShowStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * Clean data transfer object representing a scheduled show.
 */
public record ShowResponse(
        Long id,
        Long movieId,
        String movieTitle,
        Integer movieDurationMinutes,
        String moviePosterUrl,
        Long screenId,
        String screenName,
        String screenType,
        Long theatreId,
        String theatreName,
        String theatreCity,
        Instant startTime,
        Instant endTime,
        String formattedStartTime,
        String formattedEndTime,
        BigDecimal basePrice,
        Integer availableSeats,
        Integer totalSeats,
        ShowStatus status,
        Map<SeatType, BigDecimal> categoryPricing,
        Instant createdAt,
        Instant updatedAt
) {
}
