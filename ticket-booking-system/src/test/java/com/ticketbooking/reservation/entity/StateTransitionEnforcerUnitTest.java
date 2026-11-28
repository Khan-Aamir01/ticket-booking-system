package com.ticketbooking.reservation.entity;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.state.StateTransitionEnforcer;
import com.ticketbooking.show.entity.ShowSeatStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StateTransitionEnforcerUnitTest {

    // =========================================================================
    // Reservation State Machine Tests
    // =========================================================================

    @Test
    @DisplayName("Reservation: HELD is permitted to transition to CONFIRMED, EXPIRED, and CANCELLED")
    void shouldAllowValidReservationTransitionsFromHeld() {
        assertThatCode(() -> StateTransitionEnforcer.validateReservationTransition(
                ReservationStatus.HELD, ReservationStatus.CONFIRMED, 101L))
                .doesNotThrowAnyException();

        assertThatCode(() -> StateTransitionEnforcer.validateReservationTransition(
                ReservationStatus.HELD, ReservationStatus.EXPIRED, 101L))
                .doesNotThrowAnyException();

        assertThatCode(() -> StateTransitionEnforcer.validateReservationTransition(
                ReservationStatus.HELD, ReservationStatus.CANCELLED, 101L))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = ReservationStatus.class, names = {"HELD", "EXPIRED", "CANCELLED"})
    @DisplayName("Reservation: CONFIRMED is terminal and cannot transition to any other status")
    void shouldRejectTransitionsFromConfirmed(ReservationStatus target) {
        assertThatThrownBy(() -> StateTransitionEnforcer.validateReservationTransition(
                ReservationStatus.CONFIRMED, target, 202L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Illegal reservation state transition from 'CONFIRMED' to '" + target + "'");
    }

    @ParameterizedTest
    @EnumSource(value = ReservationStatus.class, names = {"HELD", "CONFIRMED", "CANCELLED"})
    @DisplayName("Reservation: EXPIRED is terminal and cannot transition to any other status")
    void shouldRejectTransitionsFromExpired(ReservationStatus target) {
        assertThatThrownBy(() -> StateTransitionEnforcer.validateReservationTransition(
                ReservationStatus.EXPIRED, target, 303L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Illegal reservation state transition from 'EXPIRED' to '" + target + "'");
    }

    @ParameterizedTest
    @EnumSource(value = ReservationStatus.class, names = {"HELD", "CONFIRMED", "EXPIRED"})
    @DisplayName("Reservation: CANCELLED is terminal and cannot transition to any other status")
    void shouldRejectTransitionsFromCancelled(ReservationStatus target) {
        assertThatThrownBy(() -> StateTransitionEnforcer.validateReservationTransition(
                ReservationStatus.CANCELLED, target, 404L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Illegal reservation state transition from 'CANCELLED' to '" + target + "'");
    }

    // =========================================================================
    // ShowSeat State Machine Tests
    // =========================================================================

    @Test
    @DisplayName("ShowSeat: AVAILABLE can transition to HELD or BOOKED")
    void shouldAllowValidShowSeatTransitionsFromAvailable() {
        assertThatCode(() -> StateTransitionEnforcer.validateShowSeatTransition(
                ShowSeatStatus.AVAILABLE, ShowSeatStatus.HELD, 501L))
                .doesNotThrowAnyException();

        assertThatCode(() -> StateTransitionEnforcer.validateShowSeatTransition(
                ShowSeatStatus.AVAILABLE, ShowSeatStatus.BOOKED, 501L))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("ShowSeat: HELD can transition to AVAILABLE, BOOKED, or re-held (HELD)")
    void shouldAllowValidShowSeatTransitionsFromHeld() {
        assertThatCode(() -> StateTransitionEnforcer.validateShowSeatTransition(
                ShowSeatStatus.HELD, ShowSeatStatus.AVAILABLE, 601L))
                .doesNotThrowAnyException();

        assertThatCode(() -> StateTransitionEnforcer.validateShowSeatTransition(
                ShowSeatStatus.HELD, ShowSeatStatus.BOOKED, 601L))
                .doesNotThrowAnyException();

        assertThatCode(() -> StateTransitionEnforcer.validateShowSeatTransition(
                ShowSeatStatus.HELD, ShowSeatStatus.HELD, 601L))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = ShowSeatStatus.class, names = {"AVAILABLE", "HELD"})
    @DisplayName("ShowSeat: BOOKED is terminal and cannot transition back to AVAILABLE or HELD")
    void shouldRejectTransitionsFromBooked(ShowSeatStatus target) {
        assertThatThrownBy(() -> StateTransitionEnforcer.validateShowSeatTransition(
                ShowSeatStatus.BOOKED, target, 701L))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Illegal show seat state transition from 'BOOKED' to '" + target + "'");
    }
}
