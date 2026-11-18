package com.ticketbooking.common.exception;

import org.springframework.http.HttpStatus;

import java.util.Collection;

/**
 * Thrown when one or more requested seats cannot be reserved because they are already LOCKED or BOOKED.
 * Represents a business state conflict under concurrent customer requests.
 * Maps to HTTP 409 CONFLICT.
 */
public class SeatUnavailableException extends BaseException {

    public static final String DEFAULT_CODE = "SEAT_UNAVAILABLE";

    public SeatUnavailableException(String message) {
        super(message, HttpStatus.CONFLICT, DEFAULT_CODE);
    }

    public SeatUnavailableException(Long showId, Collection<?> seatIdentifiers) {
        super("Seats %s are unavailable for show %d (already locked or booked by another customer)"
                .formatted(seatIdentifiers, showId),
              HttpStatus.CONFLICT,
              DEFAULT_CODE);
    }
}
