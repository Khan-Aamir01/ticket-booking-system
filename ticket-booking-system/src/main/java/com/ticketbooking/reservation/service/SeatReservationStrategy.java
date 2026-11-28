package com.ticketbooking.reservation.service;

import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;

/**
 * Strategy interface for seat acquisition and temporary checkout hold placement.
 * Defines the contract allowing different concurrency management paradigms
 * (e.g., JVM ReentrantLock, DB Pessimistic Locking, Redis Distributed Lock, Optimistic CAS).
 */
public interface SeatReservationStrategy {

    /**
     * Attempts to acquire and place a temporary checkout hold on requested show seats.
     *
     * @param request the reservation creation request
     * @param userId  the authenticated user ID
     * @return the created Reservation details
     */
    ReservationResponse reserveSeats(CreateReservationRequest request, Long userId);

    /**
     * Returns the unique name of this concurrency protection strategy.
     */
    String getStrategyName();
}
