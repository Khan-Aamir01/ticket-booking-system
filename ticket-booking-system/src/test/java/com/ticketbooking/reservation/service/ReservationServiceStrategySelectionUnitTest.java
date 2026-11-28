package com.ticketbooking.reservation.service;

import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.reservation.config.ReservationProperties;
import com.ticketbooking.reservation.dto.CreateReservationRequest;
import com.ticketbooking.reservation.dto.ReservationResponse;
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
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ReservationService Strategy Selection Unit Tests")
class ReservationServiceStrategySelectionUnitTest {

    @Mock
    private SeatReservationStrategy conditionalUpdateStrategy;

    @Mock
    private SeatReservationStrategy pessimisticLockStrategy;

    @Mock
    private SeatReservationStrategy jvmLockStrategy;

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ReservationMapper reservationMapper;

    private ReservationProperties reservationProperties;
    private ReservationService reservationService;

    @BeforeEach
    void setUp() {
        when(conditionalUpdateStrategy.getStrategyName()).thenReturn("CONDITIONAL_UPDATE");
        when(pessimisticLockStrategy.getStrategyName()).thenReturn("PESSIMISTIC_WRITE");
        when(jvmLockStrategy.getStrategyName()).thenReturn("JVM_LOCK");

        reservationProperties = new ReservationProperties();
        reservationProperties.setStrategy(ReservationProperties.StrategyType.CONDITIONAL_UPDATE);

        reservationService = new ReservationService(
                List.of(conditionalUpdateStrategy, pessimisticLockStrategy, jvmLockStrategy),
                reservationProperties,
                reservationRepository,
                userRepository,
                reservationMapper
        );
    }

    @Test
    @DisplayName("Should select CONDITIONAL_UPDATE strategy by default")
    void shouldSelectConditionalUpdateByDefault() {
        SeatReservationStrategy active = reservationService.getActiveStrategy();
        assertThat(active.getStrategyName()).isEqualTo("CONDITIONAL_UPDATE");
    }

    @Test
    @DisplayName("Should dynamically switch to PESSIMISTIC_WRITE when configured")
    void shouldSelectPessimisticWriteWhenConfigured() {
        reservationProperties.setStrategy(ReservationProperties.StrategyType.PESSIMISTIC_WRITE);
        SeatReservationStrategy active = reservationService.getActiveStrategy();
        assertThat(active.getStrategyName()).isEqualTo("PESSIMISTIC_WRITE");
    }

    @Test
    @DisplayName("Should dynamically switch to JVM_LOCK when configured")
    void shouldSelectJvmLockWhenConfigured() {
        reservationProperties.setStrategy(ReservationProperties.StrategyType.JVM_LOCK);
        SeatReservationStrategy active = reservationService.getActiveStrategy();
        assertThat(active.getStrategyName()).isEqualTo("JVM_LOCK");
    }

    @Test
    @DisplayName("Should route createReservation to active strategy with authenticated user ID")
    void shouldRouteCreateReservationToActiveStrategy() {
        User user = User.builder().fullName("Customer").email("cust@mail.com").role(UserRole.CUSTOMER).build();
        ReflectionTestUtils.setField(user, "id", 777L);

        when(userRepository.findByEmail("cust@mail.com")).thenReturn(Optional.of(user));

        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("cust@mail.com");

        CreateReservationRequest request = new CreateReservationRequest(1L, List.of(10L, 11L), "key-123");
        ReservationResponse mockResp = mock(ReservationResponse.class);
        when(conditionalUpdateStrategy.reserveSeats(eq(request), eq(777L))).thenReturn(mockResp);

        ReservationResponse result = reservationService.createReservation(request, auth);

        assertThat(result).isSameAs(mockResp);
        verify(conditionalUpdateStrategy).reserveSeats(eq(request), eq(777L));
    }
}
