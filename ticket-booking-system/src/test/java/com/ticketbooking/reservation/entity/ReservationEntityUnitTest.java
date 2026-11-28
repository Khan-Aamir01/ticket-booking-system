package com.ticketbooking.reservation.entity;

import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReservationEntityUnitTest {

    private User testUser;
    private Show testShow;

    @BeforeEach
    void setUp() {
        testUser = User.builder()
                .email("customer@cinema.com")
                .fullName("John Customer")
                .role(UserRole.CUSTOMER)
                .build();
        ReflectionTestUtils.setField(testUser, "id", 10L);

        Movie movie = Movie.builder().title("Inception").durationMinutes(148).isActive(true).build();
        Screen screen = Screen.builder().name("Audi 1").totalSeats(100).isActive(true).build();

        testShow = Show.builder()
                .movie(movie)
                .screen(screen)
                .showTime(Instant.now().plus(2, ChronoUnit.HOURS))
                .endTime(Instant.now().plus(5, ChronoUnit.HOURS))
                .basePrice(new BigDecimal("250.00"))
                .status(ShowStatus.SCHEDULED)
                .build();
        ReflectionTestUtils.setField(testShow, "id", 20L);
    }

    @Test
    @DisplayName("Should successfully construct Reservation with HELD status and default version 0")
    void shouldConstructReservation() {
        String idempotencyKey = UUID.randomUUID().toString();
        String token = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(5, ChronoUnit.MINUTES);

        Reservation reservation = Reservation.builder()
                .idempotencyKey(idempotencyKey)
                .reservationToken(token)
                .user(testUser)
                .show(testShow)
                .totalAmount(new BigDecimal("500.00"))
                .expiresAt(expiresAt)
                .status(ReservationStatus.HELD)
                .build();
        ReflectionTestUtils.setField(reservation, "id", 100L);

        assertThat(reservation.getId()).isEqualTo(100L);
        assertThat(reservation.getIdempotencyKey()).isEqualTo(idempotencyKey);
        assertThat(reservation.getReservationToken()).isEqualTo(token);
        assertThat(reservation.getUser()).isEqualTo(testUser);
        assertThat(reservation.getShow()).isEqualTo(testShow);
        assertThat(reservation.getTotalAmount()).isEqualByComparingTo(new BigDecimal("500.00"));
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.HELD);
        assertThat(reservation.getVersion()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Should transition from HELD to CONFIRMED successfully")
    void shouldConfirmReservation() {
        Reservation reservation = createHeldReservation();
        reservation.confirm();

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    @DisplayName("Should transition from HELD to EXPIRED successfully")
    void shouldExpireReservation() {
        Reservation reservation = createHeldReservation();
        reservation.expire();

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
    }

    @Test
    @DisplayName("Should transition from HELD to CANCELLED successfully")
    void shouldCancelReservation() {
        Reservation reservation = createHeldReservation();
        reservation.cancel();

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
    }

    @Test
    @DisplayName("Should reject illegal transition from CONFIRMED to EXPIRED with InvalidStateException")
    void shouldRejectTransitionFromConfirmed() {
        Reservation reservation = createHeldReservation();
        reservation.confirm();

        assertThatThrownBy(reservation::expire)
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Illegal reservation state transition from 'CONFIRMED' to 'EXPIRED'");
    }

    @Test
    @DisplayName("isExpired: Should return true when expiresAt has passed")
    void shouldCorrectlyEvaluateExpiredHold() {
        Instant pastTime = Instant.now().minus(1, ChronoUnit.MINUTES);
        Reservation reservation = Reservation.builder()
                .idempotencyKey("key-1")
                .reservationToken("token-1")
                .user(testUser)
                .show(testShow)
                .totalAmount(new BigDecimal("250.00"))
                .expiresAt(pastTime)
                .status(ReservationStatus.HELD)
                .build();

        assertThat(reservation.isExpired(Instant.now())).isTrue();
    }

    @Test
    @DisplayName("isExpired: Should return false when expiresAt is in the future")
    void shouldReturnFalseForActiveHold() {
        Instant futureTime = Instant.now().plus(5, ChronoUnit.MINUTES);
        Reservation reservation = Reservation.builder()
                .idempotencyKey("key-2")
                .reservationToken("token-2")
                .user(testUser)
                .show(testShow)
                .totalAmount(new BigDecimal("250.00"))
                .expiresAt(futureTime)
                .status(ReservationStatus.HELD)
                .build();

        assertThat(reservation.isExpired(Instant.now())).isFalse();
    }

    @Test
    @DisplayName("Should associate ReservationSeats bidirectionally")
    void shouldAssociateReservationSeats() {
        Reservation reservation = createHeldReservation();

        Seat physicalSeat = Seat.builder().seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build();
        ShowSeat showSeat = ShowSeat.builder().seat(physicalSeat).show(testShow).price(new BigDecimal("250.00")).build();
        ReflectionTestUtils.setField(showSeat, "id", 501L);

        ReservationSeat reservationSeat = ReservationSeat.builder()
                .showSeat(showSeat)
                .price(new BigDecimal("250.00"))
                .build();

        reservation.addReservationSeat(reservationSeat);

        assertThat(reservation.getReservationSeats()).hasSize(1);
        assertThat(reservation.getReservationSeats().get(0).getReservation()).isEqualTo(reservation);
        assertThat(reservation.getReservationSeats().get(0).getShowSeat()).isEqualTo(showSeat);
    }

    private Reservation createHeldReservation() {
        Reservation res = Reservation.builder()
                .idempotencyKey(UUID.randomUUID().toString())
                .reservationToken(UUID.randomUUID().toString())
                .user(testUser)
                .show(testShow)
                .totalAmount(new BigDecimal("250.00"))
                .expiresAt(Instant.now().plus(5, ChronoUnit.MINUTES))
                .status(ReservationStatus.HELD)
                .build();
        ReflectionTestUtils.setField(res, "id", 101L);
        return res;
    }
}
