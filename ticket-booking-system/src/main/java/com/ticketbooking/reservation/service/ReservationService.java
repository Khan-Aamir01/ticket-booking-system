package com.ticketbooking.reservation.service;

import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.common.metrics.BookingMetricsService;
import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.mapper.ReservationMapper;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * High-level orchestration service for checkout reservations.
 * Dynamically routes seat acquisition to the configured {@link SeatReservationStrategy}
 * based on {@code reservation.strategy} (defaults to CONDITIONAL_UPDATE / Variant C).
 */
@Slf4j
@Service
public class ReservationService {

    private final Map<String, SeatReservationStrategy> strategyMap;
    private final ReservationProperties reservationProperties;
    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;
    private final ReservationMapper reservationMapper;

    @Autowired(required = false)
    private BookingMetricsService metricsService;

    public ReservationService(
            List<SeatReservationStrategy> strategies,
            ReservationProperties reservationProperties,
            ReservationRepository reservationRepository,
            UserRepository userRepository,
            ReservationMapper reservationMapper
    ) {
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(SeatReservationStrategy::getStrategyName, Function.identity()));
        this.reservationProperties = reservationProperties;
        this.reservationRepository = reservationRepository;
        this.userRepository = userRepository;
        this.reservationMapper = reservationMapper;

        log.info("Initialized ReservationService with active strategy '{}'. Available strategies: {}",
                reservationProperties.getStrategy().name(), strategyMap.keySet());
    }

    /**
     * Resolves the configured strategy based on {@code reservation.strategy}.
     */
    public SeatReservationStrategy getActiveStrategy() {
        String strategyName = reservationProperties.getStrategy().name();
        SeatReservationStrategy strategy = strategyMap.get(strategyName);
        if (strategy == null) {
            log.warn("Strategy '{}' not found in registry. Falling back to CONDITIONAL_UPDATE", strategyName);
            return strategyMap.getOrDefault("CONDITIONAL_UPDATE", strategyMap.values().iterator().next());
        }
        return strategy;
    }

    /**
     * Creates a temporary checkout hold on requested seats using the active configured strategy.
     */
    public ReservationResponse createReservation(CreateReservationRequest request, Authentication authentication) {
        String email = authentication.getName();
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", email));

        if (metricsService != null) {
            metricsService.recordReservationAttempt();
        }
        SeatReservationStrategy strategy = getActiveStrategy();
        log.debug("Executing seat reservation with strategy: {}", strategy.getStrategyName());
        try {
            return strategy.reserveSeats(request, user.getId());
        } catch (SeatUnavailableException
                 | ObjectOptimisticLockingFailureException
                 | PessimisticLockingFailureException ex) {
            if (metricsService != null) {
                metricsService.recordReservationConflict();
            }
            throw ex;
        }
    }

    /**
     * Retrieves reservation details ensuring customer owns the reservation or is ADMIN.
     */
    @Transactional(readOnly = true)
    public ReservationResponse getReservationById(Long id, Authentication authentication) {
        Reservation reservation = reservationRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation", id));

        validateOwnershipOrAdmin(reservation, authentication);
        return reservationMapper.toResponse(reservation);
    }

    /**
     * Looks up reservation by unique checkout token, ensuring caller owns the reservation or is ADMIN.
     */
    @Transactional(readOnly = true)
    public ReservationResponse getReservationByToken(String token, Authentication authentication) {
        Reservation reservation = reservationRepository.findByReservationToken(token)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation", token));

        validateOwnershipOrAdmin(reservation, authentication);
        return reservationMapper.toResponse(reservation);
    }

    private void validateOwnershipOrAdmin(Reservation reservation, Authentication authentication) {
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));

        if (!isAdmin && !reservation.getUser().getEmail().equalsIgnoreCase(authentication.getName())) {
            throw new AccessDeniedException("You are not authorized to view this reservation");
        }
    }
}
