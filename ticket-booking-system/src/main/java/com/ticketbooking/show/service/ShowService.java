package com.ticketbooking.show.service;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.show.dto.CreateShowRequest;
import com.ticketbooking.show.dto.ShowResponse;
import com.ticketbooking.show.dto.ShowSeatResponse;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.mapper.ShowMapper;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.show.repository.ShowSeatBatchRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.service.TheatreAuthorizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Service managing scheduled movie screenings, concurrency-safe interval collision prevention,
 * movie buffer calculations, and per-category seat pricing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShowService {

    private final ShowRepository showRepository;
    private final ShowSeatRepository showSeatRepository;
    private final ShowSeatBatchRepository showSeatBatchRepository;
    private final MovieRepository movieRepository;
    private final ScreenRepository screenRepository;
    private final SeatRepository seatRepository;
    private final ShowMapper showMapper;
    private final TheatreAuthorizationService authorizationService;

    /**
     * Creates a new show.
     * Concurrency guarantee: Uses PESSIMISTIC_WRITE lock on the Screen record to serialize
     * schedule checks and inserts for the same screen, eliminating check-then-insert race conditions.
     */
    @Transactional
    public ShowResponse createShow(CreateShowRequest request, Authentication authentication) {
        Instant now = Instant.now();
        if (request.startTime().isBefore(now)) {
            throw new IllegalArgumentException("Show start time cannot be in the past: " + request.startTime());
        }

        Movie movie = movieRepository.findByIdAndIsActiveTrue(request.movieId())
                .orElseThrow(() -> new ResourceNotFoundException("Movie", request.movieId()));

        Instant computedEndTime = calculateAndValidateEndTime(request, movie);

        // Concurrency-safe: Exclusive row lock on Screen row serializes schedule inserts for this screen
        Screen screen = screenRepository.findByIdWithLock(request.screenId())
                .orElseThrow(() -> new ResourceNotFoundException("Screen", request.screenId()));

        // Role authorization check (ADMIN or assigned THEATRE_MANAGER)
        authorizationService.verifyCanManageTheatre(screen.getTheatre(), authentication);

        // Mathematical overlap check: [S1, E1) collides with [S2, E2) iff S1 < E2 AND E1 > S2
        boolean hasOverlap = showRepository.hasOverlappingShows(
                screen.getId(),
                ShowStatus.SCHEDULED,
                request.startTime(),
                computedEndTime
        );

        if (hasOverlap) {
            log.warn("Rejected overlapping show on screen {} ('{}') between {} and {}",
                    screen.getId(), screen.getName(), request.startTime(), computedEndTime);
            throw new InvalidStateException(
                    "Screen '%s' already has an overlapping show scheduled during the requested time window [%s to %s]"
                            .formatted(screen.getName(), request.startTime(), computedEndTime)
            );
        }

        Show show = Show.builder()
                .movie(movie)
                .screen(screen)
                .showTime(request.startTime())
                .endTime(computedEndTime)
                .basePrice(request.basePrice())
                .status(ShowStatus.SCHEDULED)
                .availableSeats(0)
                .build();

        Show savedShow = showRepository.save(show);

        // Populate ShowSeat inventory instances for every physical seat in the auditorium using JDBC batching
        List<Seat> physicalSeats = seatRepository.findByScreenIdOrderBySeatRowAscSeatNumberAsc(screen.getId());
        Map<SeatType, BigDecimal> pricing = (request.categoryPricing() != null)
                ? request.categoryPricing()
                : Map.of();

        int totalSeatsCreated = showSeatBatchRepository.batchInsertShowSeats(
                savedShow.getId(), physicalSeats, pricing, request.basePrice()
        );
        savedShow.setAvailableSeats(totalSeatsCreated);
        showRepository.save(savedShow);

        log.info("Created show id: {} for movie '{}' on screen '{}' [{} to {}] with {} seats (batch size: {})",
                savedShow.getId(), movie.getTitle(), screen.getName(),
                savedShow.getShowTime(), savedShow.getEndTime(), totalSeatsCreated, showSeatBatchRepository.getBatchSize());

        return showMapper.toResponse(savedShow, pricing, request.timeZone());
    }

    /**
     * Retrieves all show seats for a given show in a single efficient query (no N+1).
     * Any HELD (or LOCKED) seat whose hold_expires_at timestamp has passed is evaluated
     * as AVAILABLE in the response.
     */
    @Transactional(readOnly = true)
    public List<ShowSeatResponse> getShowSeats(Long showId) {
        if (!showRepository.existsById(showId)) {
            throw new ResourceNotFoundException("Show", showId);
        }

        Instant now = Instant.now();
        List<ShowSeat> showSeats = showSeatRepository.findByShowIdWithSeats(showId);
        return showSeats.stream()
                .map(ss -> ShowSeatResponse.of(
                        ss.getId(),
                        ss.getSeat().getId(),
                        ss.getSeat().getSeatNumber(),
                        ss.getSeat().getSeatRow(),
                        ss.getSeat().getSeatType(),
                        ss.getPrice(),
                        ss.getStatus(),
                        ss.getHoldExpiresAt(),
                        now
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public ShowResponse getShowById(Long id, String timeZone) {
        Show show = showRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Show", id));

        Map<SeatType, BigDecimal> pricing = extractPricingFromShowSeats(id, show.getBasePrice());
        return showMapper.toResponse(show, pricing, timeZone);
    }

    @Transactional(readOnly = true)
    public List<ShowResponse> getShows(
            Long movieId,
            Long theatreId,
            Long screenId,
            LocalDate date,
            String timeZone
    ) {
        ZoneId zone = (timeZone != null && !timeZone.isBlank()) ? ZoneId.of(timeZone) : ZoneId.of("UTC");

        Instant fromTime = null;
        Instant toTime = null;
        if (date != null) {
            fromTime = date.atStartOfDay(zone).toInstant();
            toTime = date.plusDays(1).atStartOfDay(zone).toInstant();
        }

        List<Show> shows = showRepository.searchShows(movieId, theatreId, screenId, ShowStatus.SCHEDULED, fromTime, toTime);
        return shows.stream()
                .map(s -> showMapper.toResponse(s, extractPricingFromShowSeats(s.getId(), s.getBasePrice()), timeZone))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ShowResponse> getShowsByMovie(Long movieId, String timeZone) {
        movieRepository.findByIdAndIsActiveTrue(movieId)
                .orElseThrow(() -> new ResourceNotFoundException("Movie", movieId));

        List<Show> shows = showRepository.findUpcomingShowsByMovie(movieId, Instant.now());
        return shows.stream()
                .map(s -> showMapper.toResponse(s, extractPricingFromShowSeats(s.getId(), s.getBasePrice()), timeZone))
                .toList();
    }

    private Instant calculateAndValidateEndTime(CreateShowRequest request, Movie movie) {
        long movieDurationMinutes = movie.getDurationMinutes();

        if (request.endTime() != null) {
            if (!request.endTime().isAfter(request.startTime())) {
                throw new IllegalArgumentException("Show end time must be strictly after start time");
            }
            long requestedMinutes = Duration.between(request.startTime(), request.endTime()).toMinutes();
            if (requestedMinutes < movieDurationMinutes) {
                throw new IllegalArgumentException(
                        "Show duration (%d mins) cannot be shorter than movie duration (%d mins)"
                                .formatted(requestedMinutes, movieDurationMinutes)
                );
            }
            return request.endTime();
        }

        // Derive endTime: movie duration + turnaround buffer (default 20 mins for cleaning/admissions)
        int bufferMinutes = request.getBufferMinutesOrDefault();
        return request.startTime().plus(Duration.ofMinutes(movieDurationMinutes + bufferMinutes));
    }

    private Map<SeatType, BigDecimal> extractPricingFromShowSeats(Long showId, BigDecimal defaultBasePrice) {
        Map<SeatType, BigDecimal> map = new HashMap<>();
        List<ShowSeat> seats = showSeatRepository.findByShowIdWithSeats(showId);
        for (ShowSeat ss : seats) {
            map.putIfAbsent(ss.getSeat().getSeatType(), ss.getPrice());
        }
        if (map.isEmpty()) {
            map.put(SeatType.REGULAR, defaultBasePrice);
        }
        return map;
    }
}
