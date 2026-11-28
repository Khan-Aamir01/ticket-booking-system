package com.ticketbooking.theatre.repository;

import com.ticketbooking.theatre.entity.Screen;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA repository for Screen entities.
 */
@Repository
public interface ScreenRepository extends JpaRepository<Screen, Long> {

    Optional<Screen> findByIdAndIsActiveTrue(Long id);

    /**
     * Acquires an exclusive row-level lock (SELECT FOR UPDATE) on the Screen row.
     * Used during show creation to serialize concurrent schedule insertions for the same screen
     * and eliminate time-overlap race conditions.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Screen s WHERE s.id = :id AND s.isActive = true")
    Optional<Screen> findByIdWithLock(@Param("id") Long id);

    List<Screen> findByTheatreIdAndIsActiveTrue(Long theatreId);

    boolean existsByTheatreIdAndNameIgnoreCase(Long theatreId, String name);

    boolean existsByTheatreIdAndNameIgnoreCaseAndIdNot(Long theatreId, String name, Long id);
}
