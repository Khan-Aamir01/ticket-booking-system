package com.ticketbooking.seat.mapper;

import com.ticketbooking.seat.dto.SeatLayoutResponse;
import com.ticketbooking.seat.dto.SeatResponse;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.theatre.entity.Screen;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Mapper converting Seat entities and DTOs.
 */
@Component
public class SeatMapper {

    public SeatResponse toResponse(Seat seat) {
        if (seat == null) {
            return null;
        }

        return new SeatResponse(
                seat.getId(),
                seat.getScreen().getId(),
                seat.getSeatNumber(),
                seat.getSeatRow(),
                seat.getSeatType()
        );
    }

    public SeatLayoutResponse toLayoutResponse(Screen screen, List<Seat> seats) {
        List<SeatResponse> seatResponses = seats.stream()
                .map(this::toResponse)
                .toList();

        return new SeatLayoutResponse(
                screen.getId(),
                screen.getName(),
                screen.getTheatre().getId(),
                screen.getTheatre().getName(),
                screen.getTotalSeats(),
                seatResponses.size(),
                seatResponses
        );
    }
}
