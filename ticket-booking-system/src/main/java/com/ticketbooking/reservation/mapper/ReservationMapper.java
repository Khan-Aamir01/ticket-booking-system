package com.ticketbooking.reservation.mapper;

import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.dto.ReservedSeatDto;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationSeat;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

@Component
public class ReservationMapper {

    public ReservationResponse toResponse(Reservation reservation) {
        if (reservation == null) {
            return null;
        }

        List<ReservedSeatDto> seatDtos = (reservation.getReservationSeats() != null)
                ? reservation.getReservationSeats().stream()
                .map(this::toSeatDto)
                .toList()
                : Collections.emptyList();

        String movieTitle = reservation.getShow() != null && reservation.getShow().getMovie() != null
                ? reservation.getShow().getMovie().getTitle()
                : null;

        String screenName = reservation.getShow() != null && reservation.getShow().getScreen() != null
                ? reservation.getShow().getScreen().getName()
                : null;

        String theatreName = reservation.getShow() != null && reservation.getShow().getScreen() != null
                && reservation.getShow().getScreen().getTheatre() != null
                ? reservation.getShow().getScreen().getTheatre().getName()
                : null;

        String userEmail = reservation.getUser() != null ? reservation.getUser().getEmail() : null;

        return new ReservationResponse(
                reservation.getId(),
                reservation.getReservationToken(),
                reservation.getIdempotencyKey(),
                reservation.getUser() != null ? reservation.getUser().getId() : null,
                userEmail,
                reservation.getShow() != null ? reservation.getShow().getId() : null,
                movieTitle,
                theatreName,
                screenName,
                reservation.getStatus(),
                reservation.getTotalAmount(),
                reservation.getExpiresAt(),
                seatDtos,
                reservation.getCreatedAt()
        );
    }

    private ReservedSeatDto toSeatDto(ReservationSeat rs) {
        if (rs == null || rs.getShowSeat() == null) {
            return null;
        }
        var showSeat = rs.getShowSeat();
        var physicalSeat = showSeat.getSeat();

        return new ReservedSeatDto(
                showSeat.getId(),
                physicalSeat != null ? physicalSeat.getId() : null,
                physicalSeat != null ? physicalSeat.getSeatNumber() : null,
                physicalSeat != null ? physicalSeat.getSeatRow() : null,
                physicalSeat != null ? physicalSeat.getSeatType() : null,
                rs.getPrice()
        );
    }
}
