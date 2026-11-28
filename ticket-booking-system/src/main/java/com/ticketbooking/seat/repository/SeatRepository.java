package com.ticketbooking.seat.repository;

import com.ticketbooking.seat.entity.Seat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * Spring Data JPA repository for physical Seat blueprints.
 */
@Repository
public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByScreenIdOrderBySeatRowAscSeatNumberAsc(Long screenId);

    boolean existsByScreenIdAndSeatNumber(Long screenId, String seatNumber);

    List<Seat> findByScreenIdAndSeatNumberIn(Long screenId, Collection<String> seatNumbers);

    long countByScreenId(Long screenId);

    void deleteByScreenId(Long screenId);
}
