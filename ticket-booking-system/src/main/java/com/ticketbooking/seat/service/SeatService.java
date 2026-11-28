package com.ticketbooking.seat.service;

import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.seat.dto.BulkSeatLayoutRequest;
import com.ticketbooking.seat.dto.RowLayoutRequest;
import com.ticketbooking.seat.dto.SeatLayoutResponse;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.mapper.SeatMapper;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.service.TheatreAuthorizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Service managing physical auditorium seat generation, bulk layout blueprints, and seat querying.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SeatService {

    private final SeatRepository seatRepository;
    private final ScreenRepository screenRepository;
    private final SeatMapper seatMapper;
    private final TheatreAuthorizationService authorizationService;

    @Transactional
    public SeatLayoutResponse createBulkSeatLayout(Long screenId, BulkSeatLayoutRequest request, Authentication authentication) {
        Screen screen = screenRepository.findByIdAndIsActiveTrue(screenId)
                .orElseThrow(() -> new ResourceNotFoundException("Screen", screenId));

        // Enforce RBAC: ADMIN or assigned THEATRE_MANAGER
        authorizationService.verifyCanManageTheatre(screen.getTheatre(), authentication);

        List<Seat> candidateSeats = generateAndValidateSeats(screen, request);

        // Check for conflicts against seats already stored in the database
        List<String> candidateNumbers = candidateSeats.stream().map(Seat::getSeatNumber).toList();
        List<Seat> existingInDb = seatRepository.findByScreenIdAndSeatNumberIn(screenId, candidateNumbers);
        if (!existingInDb.isEmpty()) {
            List<String> conflicts = existingInDb.stream().map(Seat::getSeatNumber).toList();
            log.warn("Rejected seat creation: {} seats already exist in screen {}", conflicts.size(), screenId);
            throw new DuplicateResourceException(
                    "Seats already exist in screen '%s': %s".formatted(screen.getName(), conflicts)
            );
        }

        List<Seat> savedSeats = seatRepository.saveAll(candidateSeats);
        log.info("Successfully created layout with {} seats for screen id: {} ('{}')",
                savedSeats.size(), screenId, screen.getName());

        return seatMapper.toLayoutResponse(screen, savedSeats);
    }

    @Transactional(readOnly = true)
    public SeatLayoutResponse getSeatLayoutByScreenId(Long screenId) {
        Screen screen = screenRepository.findByIdAndIsActiveTrue(screenId)
                .orElseThrow(() -> new ResourceNotFoundException("Screen", screenId));

        List<Seat> seats = seatRepository.findByScreenIdOrderBySeatRowAscSeatNumberAsc(screenId);
        return seatMapper.toLayoutResponse(screen, seats);
    }

    /**
     * Validates layout parameters, detects duplicate seat numbers in request, and builds candidate Seat entities.
     */
    private List<Seat> generateAndValidateSeats(Screen screen, BulkSeatLayoutRequest request) {
        if (request == null || (!request.isUniformGrid() && !request.isTieredLayout())) {
            throw new IllegalArgumentException(
                    "Invalid layout request: Must provide either uniform grid (rows, seatsPerRow, category) or rowLayouts list"
            );
        }

        List<Seat> seats = new ArrayList<>();
        Set<String> seenNumbers = new HashSet<>();

        if (request.isUniformGrid()) {
            validateUniformGridRequest(request);
            for (String row : request.rows()) {
                String cleanRow = row.trim().toUpperCase();
                for (int num = 1; num <= request.seatsPerRow(); num++) {
                    String seatNumber = cleanRow + num;
                    if (!seenNumbers.add(seatNumber)) {
                        throw new DuplicateResourceException("Duplicate seat number '%s' detected within layout request".formatted(seatNumber));
                    }
                    seats.add(Seat.builder()
                            .screen(screen)
                            .seatRow(cleanRow)
                            .seatNumber(seatNumber)
                            .seatType(request.category())
                            .build());
                }
            }
        } else {
            // Tiered layout mode
            for (RowLayoutRequest rowReq : request.rowLayouts()) {
                validateRowLayout(rowReq);
                String cleanRow = rowReq.row().trim().toUpperCase();
                for (int num = 1; num <= rowReq.seatsPerRow(); num++) {
                    String seatNumber = cleanRow + num;
                    if (!seenNumbers.add(seatNumber)) {
                        throw new DuplicateResourceException("Duplicate seat number '%s' detected within layout request".formatted(seatNumber));
                    }
                    seats.add(Seat.builder()
                            .screen(screen)
                            .seatRow(cleanRow)
                            .seatNumber(seatNumber)
                            .seatType(rowReq.category())
                            .build());
                }
            }
        }

        // Validate total seats against screen capacity
        if (seats.size() > screen.getTotalSeats()) {
            throw new IllegalArgumentException(
                    "Generated seat count (%d) exceeds configured screen capacity (%d) for screen '%s'"
                            .formatted(seats.size(), screen.getTotalSeats(), screen.getName())
            );
        }

        return seats;
    }

    private void validateUniformGridRequest(BulkSeatLayoutRequest request) {
        if (request.seatsPerRow() <= 0) {
            throw new IllegalArgumentException("Seats per row must be at least 1");
        }
        if (request.category() == null) {
            throw new IllegalArgumentException("Seat category is required");
        }
        for (String row : request.rows()) {
            if (row == null || row.trim().isEmpty()) {
                throw new IllegalArgumentException("Row label cannot be null or blank");
            }
        }
    }

    private void validateRowLayout(RowLayoutRequest rowReq) {
        if (rowReq.row() == null || rowReq.row().trim().isEmpty()) {
            throw new IllegalArgumentException("Row label cannot be null or blank");
        }
        if (rowReq.seatsPerRow() == null || rowReq.seatsPerRow() <= 0) {
            throw new IllegalArgumentException("Seats per row must be at least 1 for row " + rowReq.row());
        }
        if (rowReq.category() == null) {
            throw new IllegalArgumentException("Seat category is required for row " + rowReq.row());
        }
    }
}
