package com.ticketbooking.show.mapper;

import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.dto.ShowResponse;
import com.ticketbooking.show.entity.Show;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Map;

/**
 * Mapper converting Show entity to client-facing DTOs with timezone boundary formatting.
 */
@Component
public class ShowMapper {

    private static final DateTimeFormatter ISO_FORMATTER = DateTimeFormatter.ISO_INSTANT;

    public ShowResponse toResponse(Show show, Map<SeatType, BigDecimal> categoryPricing, String clientZoneId) {
        if (show == null) {
            return null;
        }

        ZoneId zone = (clientZoneId != null && !clientZoneId.isBlank())
                ? ZoneId.of(clientZoneId)
                : ZoneId.of("UTC");

        DateTimeFormatter localFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z").withZone(zone);

        return new ShowResponse(
                show.getId(),
                show.getMovie().getId(),
                show.getMovie().getTitle(),
                show.getMovie().getDurationMinutes(),
                show.getMovie().getPosterUrl(),
                show.getScreen().getId(),
                show.getScreen().getName(),
                show.getScreen().getScreenType().name(),
                show.getScreen().getTheatre().getId(),
                show.getScreen().getTheatre().getName(),
                show.getScreen().getTheatre().getCity(),
                show.getShowTime(),
                show.getEndTime(),
                localFormatter.format(show.getShowTime()),
                localFormatter.format(show.getEndTime()),
                show.getBasePrice(),
                show.getAvailableSeats(),
                show.getScreen().getTotalSeats(),
                show.getStatus(),
                categoryPricing != null ? categoryPricing : Collections.emptyMap(),
                show.getCreatedAt(),
                show.getUpdatedAt()
        );
    }
}
