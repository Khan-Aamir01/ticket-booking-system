package com.ticketbooking.theatre.dto;

import com.ticketbooking.theatre.entity.ScreenType;

import java.time.Instant;

/**
 * Clean data transfer object representing a screen auditorium.
 */
public record ScreenResponse(
        Long id,
        Long theatreId,
        String theatreName,
        String name,
        Integer totalSeats,
        ScreenType screenType,
        boolean isActive,
        Instant createdAt,
        Instant updatedAt
) {
}
