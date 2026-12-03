package com.ticketbooking.show.dto;

import com.ticketbooking.show.entity.ShowStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Lightweight read-only projection selecting only required Show + Movie fields,
 * bypassing Hibernate managed entity hydration and dirty-checking snapshots.
 */
public record ShowMovieSummaryDto(
        Long showId,
        Instant showTime,
        BigDecimal basePrice,
        ShowStatus status,
        Long movieId,
        String movieTitle,
        String movieLanguage,
        Integer durationMinutes
) {
}
