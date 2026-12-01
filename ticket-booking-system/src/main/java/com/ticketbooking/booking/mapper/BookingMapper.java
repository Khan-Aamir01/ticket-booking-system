package com.ticketbooking.booking.mapper;

import com.ticketbooking.booking.dto.BookingResponse;
import com.ticketbooking.booking.dto.BookingSeatResponse;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationSeat;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * Mapper component converting Booking domain entities to response DTOs.
 */
@Component
public class BookingMapper {

    public BookingResponse toResponse(Booking booking) {
        if (booking == null) {
            return null;
        }

        List<BookingSeatResponse> seatDtos = Collections.emptyList();
        Reservation reservation = booking.getReservation();
        if (reservation != null && reservation.getReservationSeats() != null) {
            seatDtos = reservation.getReservationSeats().stream()
                    .map(this::toSeatResponse)
                    .toList();
        }

        String movieTitle = booking.getShow() != null && booking.getShow().getMovie() != null
                ? booking.getShow().getMovie().getTitle()
                : null;

        String screenName = booking.getShow() != null && booking.getShow().getScreen() != null
                ? booking.getShow().getScreen().getName()
                : null;

        String theatreName = booking.getShow() != null && booking.getShow().getScreen() != null
                && booking.getShow().getScreen().getTheatre() != null
                ? booking.getShow().getScreen().getTheatre().getName()
                : null;

        String userEmail = booking.getUser() != null ? booking.getUser().getEmail() : null;

        return new BookingResponse(
                booking.getId(),
                booking.getBookingReference(),
                booking.getIdempotencyKey(),
                booking.getUser() != null ? booking.getUser().getId() : null,
                userEmail,
                booking.getShow() != null ? booking.getShow().getId() : null,
                movieTitle,
                theatreName,
                screenName,
                booking.getShow() != null ? booking.getShow().getShowTime() : null,
                reservation != null ? reservation.getId() : null,
                booking.getStatus(),
                booking.getTotalAmount(),
                booking.getBookingTime(),
                seatDtos,
                booking.getCreatedAt()
        );
    }

    private BookingSeatResponse toSeatResponse(ReservationSeat rs) {
        if (rs == null || rs.getShowSeat() == null) {
            return null;
        }
        var ss = rs.getShowSeat();
        var seat = ss.getSeat();

        return new BookingSeatResponse(
                ss.getId(),
                seat != null ? seat.getId() : null,
                seat != null ? seat.getSeatNumber() : null,
                seat != null ? seat.getSeatRow() : null,
                seat != null && seat.getSeatType() != null ? seat.getSeatType().name() : null,
                rs.getPrice()
        );
    }
}
