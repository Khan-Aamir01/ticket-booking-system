package com.ticketbooking.reservation.service;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.common.exception.SeatUnavailableException;
import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.mapper.ReservationMapper;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Task 16: ReservationService Comprehensive Unit Tests (Mockito / AssertJ)")
class ReservationServiceUnitTest {

    @Mock
    private SeatReservationStrategy seatReservationStrategy;

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ReservationMapper reservationMapper;

    @Mock
    private Authentication authentication;

    private ReservationProperties reservationProperties;
    private ReservationService reservationService;

    private User testUser;
    private Reservation testReservation;

    @BeforeEach
    void setUp() {
        when(seatReservationStrategy.getStrategyName()).thenReturn("CONDITIONAL_UPDATE");

        reservationProperties = new ReservationProperties();
        reservationProperties.setStrategy(ReservationProperties.StrategyType.CONDITIONAL_UPDATE);

        reservationService = new ReservationService(
                List.of(seatReservationStrategy),
                reservationProperties,
                reservationRepository,
                userRepository,
                reservationMapper
        );

        testUser = User.builder()
                .fullName("Alice Customer")
                .email("alice@example.com")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(testUser, "id", 10L);

        testReservation = Reservation.builder()
                .user(testUser)
                .status(ReservationStatus.HELD)
                .totalAmount(BigDecimal.valueOf(300.00))
                .build();
        ReflectionTestUtils.setField(testReservation, "id", 100L);
    }

    @Test
    @DisplayName("1. Valid reservation creation delegates to strategy with authenticated user and returns response")
    void shouldCreateReservationSuccessfully() {
        // Arrange
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1L, 2L), "idemp-valid-1");
        when(authentication.getName()).thenReturn("alice@example.com");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(testUser));

        ReservationResponse mockResponse = new ReservationResponse(
                100L, "tok-1", "idemp-valid-1", 10L, "alice@example.com", 20L,
                "Dune", "PVR", "Screen 1", ReservationStatus.HELD,
                BigDecimal.valueOf(300.00), Instant.now().plusSeconds(300), List.of(), Instant.now()
        );
        when(seatReservationStrategy.reserveSeats(request, 10L)).thenReturn(mockResponse);

        // Act
        ReservationResponse result = reservationService.createReservation(request, authentication);

        // Assert
        assertThat(result).isNotNull();
        assertThat(result.id()).isEqualTo(100L);
        assertThat(result.totalAmount()).isEqualByComparingTo("300.00");
        verify(userRepository).findByEmail("alice@example.com");
        verify(seatReservationStrategy).reserveSeats(request, 10L);
        verifyNoInteractions(reservationRepository); // No direct writes from orchestrator
    }

    @Test
    @DisplayName("2. Propagates ResourceNotFoundException when show ID does not exist")
    void shouldPropagateExceptionWhenShowNotFound() {
        CreateReservationRequest request = new CreateReservationRequest(999L, List.of(1L, 2L), "idemp-bad-show");
        when(authentication.getName()).thenReturn("alice@example.com");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(testUser));

        when(seatReservationStrategy.reserveSeats(request, 10L))
                .thenThrow(new ResourceNotFoundException("Show", 999L));

        assertThatThrownBy(() -> reservationService.createReservation(request, authentication))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Show with identifier '999' was not found");

        verify(seatReservationStrategy).reserveSeats(request, 10L);
        verifyNoInteractions(reservationRepository);
    }

    @Test
    @DisplayName("3. Propagates InvalidStateException when seat list is empty or invalid")
    void shouldPropagateExceptionWhenSeatListEmpty() {
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(), "idemp-empty-seats");
        when(authentication.getName()).thenReturn("alice@example.com");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(testUser));

        when(seatReservationStrategy.reserveSeats(request, 10L))
                .thenThrow(new InvalidStateException("At least one seat must be selected for reservation"));

        assertThatThrownBy(() -> reservationService.createReservation(request, authentication))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("At least one seat must be selected");

        verify(seatReservationStrategy).reserveSeats(request, 10L);
        verifyNoInteractions(reservationRepository);
    }

    @Test
    @DisplayName("4. Propagates SeatUnavailableException when one or more seats are already held/booked")
    void shouldPropagateExceptionWhenSeatUnavailable() {
        CreateReservationRequest request = new CreateReservationRequest(20L, List.of(1L, 2L), "idemp-unavailable");
        when(authentication.getName()).thenReturn("alice@example.com");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(testUser));

        when(seatReservationStrategy.reserveSeats(request, 10L))
                .thenThrow(new SeatUnavailableException(20L, List.of("A1")));

        assertThatThrownBy(() -> reservationService.createReservation(request, authentication))
                .isInstanceOf(SeatUnavailableException.class)
                .hasMessageContaining("unavailable for show 20");

        verify(seatReservationStrategy).reserveSeats(request, 10L);
        verifyNoInteractions(reservationRepository);
    }

    @Test
    @DisplayName("5. Blocks unauthorized customer from reading another customer's reservation (AccessDeniedException)")
    void shouldThrowAccessDeniedExceptionWhenCustomerAccessesOtherCustomerReservation() {
        // testReservation belongs to alice@example.com
        when(reservationRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(testReservation));

        // Authenticated user is bob@example.com (CUSTOMER)
        when(authentication.getName()).thenReturn("bob@example.com");
        when(authentication.getAuthorities()).thenAnswer(inv ->
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
        );

        assertThatThrownBy(() -> reservationService.getReservationById(100L, authentication))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("not authorized to view this reservation");

        verify(reservationRepository).findByIdWithDetails(100L);
        verify(reservationMapper, never()).toResponse(any());
    }

    @Test
    @DisplayName("6. Allows administrator (ROLE_ADMIN) to read any customer's reservation")
    void shouldAllowAdminToReadAnyReservation() {
        when(reservationRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(testReservation));

        // Authenticated user is admin@example.com with ROLE_ADMIN
        when(authentication.getAuthorities()).thenAnswer(inv ->
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );

        ReservationResponse mockResponse = new ReservationResponse(
                100L, "tok-1", "key", 10L, "alice@example.com", 20L,
                "Dune", "PVR", "Screen 1", ReservationStatus.HELD,
                BigDecimal.valueOf(300.00), Instant.now().plusSeconds(300), List.of(), Instant.now()
        );
        when(reservationMapper.toResponse(testReservation)).thenReturn(mockResponse);

        ReservationResponse result = reservationService.getReservationById(100L, authentication);

        assertThat(result).isNotNull();
        assertThat(result.id()).isEqualTo(100L);
        verify(reservationRepository).findByIdWithDetails(100L);
        verify(reservationMapper).toResponse(testReservation);
    }

    @Test
    @DisplayName("7. Verifies correct repository interactions and NO unintended writes in read methods")
    void shouldVerifyNoUnintendedWritesInGetMethods() {
        when(reservationRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(testReservation));
        when(authentication.getName()).thenReturn("alice@example.com");
        when(authentication.getAuthorities()).thenAnswer(inv ->
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
        );

        reservationService.getReservationById(100L, authentication);

        verify(reservationRepository).findByIdWithDetails(100L);
        verify(reservationRepository, never()).save(any());
        verify(reservationRepository, never()).delete(any());
        verifyNoMoreInteractions(reservationRepository);
    }
}
