package com.ticketbooking.show.entity;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShowSeatEntityUnitTest {

    private ShowSeat showSeat;

    @BeforeEach
    void setUp() {
        Seat physicalSeat = Seat.builder()
                .seatRow("C")
                .seatNumber("C10")
                .seatType(SeatType.PREMIUM)
                .build();
        ReflectionTestUtils.setField(physicalSeat, "id", 1L);

        showSeat = ShowSeat.builder()
                .seat(physicalSeat)
                .price(new BigDecimal("350.00"))
                .status(ShowSeatStatus.AVAILABLE)
                .build();
        ReflectionTestUtils.setField(showSeat, "id", 55L);
    }

    @Test
    @DisplayName("Should hold seat with reservationId and holdExpiresAt")
    void shouldHoldSeat() {
        Long reservationId = 999L;
        Instant expiresAt = Instant.now().plus(5, ChronoUnit.MINUTES);

        showSeat.hold(reservationId, expiresAt);

        assertThat(showSeat.getStatus()).isEqualTo(ShowSeatStatus.HELD);
        assertThat(showSeat.getReservationId()).isEqualTo(reservationId);
        assertThat(showSeat.getHoldExpiresAt()).isEqualTo(expiresAt);
    }

    @Test
    @DisplayName("Should release held seat back to AVAILABLE and clear reservation info")
    void shouldReleaseSeat() {
        showSeat.hold(999L, Instant.now().plus(5, ChronoUnit.MINUTES));
        showSeat.release();

        assertThat(showSeat.getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
        assertThat(showSeat.getReservationId()).isNull();
        assertThat(showSeat.getHoldExpiresAt()).isNull();
    }

    @Test
    @DisplayName("Should book held seat permanently upon payment confirmation")
    void shouldBookSeat() {
        showSeat.hold(999L, Instant.now().plus(5, ChronoUnit.MINUTES));
        showSeat.book();

        assertThat(showSeat.getStatus()).isEqualTo(ShowSeatStatus.BOOKED);
        assertThat(showSeat.getHoldExpiresAt()).isNull();
    }

    @Test
    @DisplayName("Should reject illegal transition from BOOKED to AVAILABLE with InvalidStateException")
    void shouldRejectTransitionFromBooked() {
        showSeat.hold(999L, Instant.now().plus(5, ChronoUnit.MINUTES));
        showSeat.book();

        assertThatThrownBy(showSeat::release)
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Illegal show seat state transition from 'BOOKED' to 'AVAILABLE'");
    }

    @Test
    @DisplayName("isHoldExpired: Should return true when hold_expires_at is in past")
    void shouldIdentifyExpiredHold() {
        showSeat.hold(999L, Instant.now().minus(2, ChronoUnit.MINUTES));

        assertThat(showSeat.isHoldExpired(Instant.now())).isTrue();
        assertThat(showSeat.getEffectiveStatus(Instant.now())).isEqualTo(ShowSeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("isHoldExpired: Should return false when hold_expires_at is in future")
    void shouldIdentifyActiveHold() {
        showSeat.hold(999L, Instant.now().plus(5, ChronoUnit.MINUTES));

        assertThat(showSeat.isHoldExpired(Instant.now())).isFalse();
        assertThat(showSeat.getEffectiveStatus(Instant.now())).isEqualTo(ShowSeatStatus.HELD);
    }
}
