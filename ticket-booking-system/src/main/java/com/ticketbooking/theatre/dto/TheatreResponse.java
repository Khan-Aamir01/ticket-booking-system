package com.ticketbooking.theatre.dto;

import java.time.Instant;

/**
 * Clean data transfer object representing a theatre venue.
 */
public record TheatreResponse(
        Long id,
        String name,
        String address,
        String city,
        String state,
        String pincode,
        String phone,
        Long managerId,
        String managerEmail,
        boolean isActive,
        Instant createdAt,
        Instant updatedAt
) {
}
