package com.ticketbooking.show.entity;

/**
 * State lifecycle of an individual seat within a specific scheduled show.
 */
public enum ShowSeatStatus {
    AVAILABLE,
    HELD,
    LOCKED,
    BOOKED
}
