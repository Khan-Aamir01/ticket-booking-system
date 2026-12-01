package com.ticketbooking.reservation.repository;

import com.ticketbooking.reservation.entity.ReservationSeat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReservationSeatRepository extends JpaRepository<ReservationSeat, Long> {

    @Query("""
        SELECT rs FROM ReservationSeat rs
        JOIN FETCH rs.showSeat ss
        JOIN FETCH ss.seat s
        WHERE rs.reservation.id = :reservationId
    """)
    List<ReservationSeat> findByReservationIdWithSeats(@Param("reservationId") Long reservationId);

    long countByReservationId(Long reservationId);
}
