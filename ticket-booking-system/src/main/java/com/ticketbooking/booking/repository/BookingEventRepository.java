package com.ticketbooking.booking.repository;

import com.ticketbooking.booking.entity.BookingEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Spring Data JPA repository for BookingEvent audit trail entities.
 */
@Repository
public interface BookingEventRepository extends JpaRepository<BookingEvent, Long> {

    List<BookingEvent> findByBookingIdOrderByCreatedAtAsc(Long bookingId);
}
