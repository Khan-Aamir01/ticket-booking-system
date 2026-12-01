package com.ticketbooking.booking.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.booking.dto.BookingResponse;
import com.ticketbooking.booking.dto.CreateBookingRequest;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.booking.entity.BookingEvent;
import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.booking.mapper.BookingMapper;
import com.ticketbooking.booking.repository.BookingEventRepository;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationSeat;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.entity.ShowSeat;
import com.ticketbooking.show.entity.ShowSeatStatus;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Task 18: BookingService Unit Tests (Mockito / AssertJ)")
class BookingServiceUnitTest {

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private BookingEventRepository bookingEventRepository;

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private UserRepository userRepository;

    @Spy
    private BookingMapper bookingMapper = new BookingMapper();

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private BookingService bookingService;

    private User customer;
    private User otherCustomer;
    private Authentication customerAuth;
    private Authentication otherCustomerAuth;
    private Authentication adminAuth;

    private Show show;
    private Reservation validHeldReservation;

    @BeforeEach
    void setUp() {
        customer = User.builder()
                .id(1L)
                .email("alice@mail.com")
                .fullName("Alice Johnson")
                .role(UserRole.CUSTOMER)
                .build();

        otherCustomer = User.builder()
                .id(2L)
                .email("bob@mail.com")
                .fullName("Bob Smith")
                .role(UserRole.CUSTOMER)
                .build();

        customerAuth = new UsernamePasswordAuthenticationToken(
                "alice@mail.com", null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
        );

        otherCustomerAuth = new UsernamePasswordAuthenticationToken(
                "bob@mail.com", null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
        );

        adminAuth = new UsernamePasswordAuthenticationToken(
                "admin@cinema.com", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );

        Theatre theatre = Theatre.builder().id(10L).name("PVR ICON").build();
        Screen screen = Screen.builder().id(20L).name("Screen 1").theatre(theatre).build();
        Movie movie = Movie.builder().id(30L).title("Inception").build();
        show = Show.builder().id(40L).screen(screen).movie(movie).build();

        Seat seat1 = Seat.builder().id(101L).seatNumber("1").seatRow("A").seatType(SeatType.REGULAR).build();
        Seat seat2 = Seat.builder().id(102L).seatNumber("2").seatRow("A").seatType(SeatType.REGULAR).build();

        ShowSeat ss1 = ShowSeat.builder().id(201L).seat(seat1).price(BigDecimal.valueOf(250.00)).status(ShowSeatStatus.HELD).build();
        ShowSeat ss2 = ShowSeat.builder().id(202L).seat(seat2).price(BigDecimal.valueOf(250.00)).status(ShowSeatStatus.HELD).build();

        validHeldReservation = Reservation.builder()
                .id(500L)
                .reservationToken("token-xyz")
                .idempotencyKey("idemp-xyz")
                .user(customer)
                .show(show)
                .status(ReservationStatus.HELD)
                .totalAmount(BigDecimal.valueOf(500.00))
                .expiresAt(Instant.now().plus(5, ChronoUnit.MINUTES))
                .build();

        ReservationSeat rs1 = ReservationSeat.builder().id(1L).reservation(validHeldReservation).showSeat(ss1).price(BigDecimal.valueOf(250.00)).build();
        ReservationSeat rs2 = ReservationSeat.builder().id(2L).reservation(validHeldReservation).showSeat(ss2).price(BigDecimal.valueOf(250.00)).build();
        validHeldReservation.setReservationSeats(List.of(rs1, rs2));
    }

    @Test
    @DisplayName("1. Successfully creates booking in PENDING_PAYMENT, computes BigDecimal total, and records BOOKING_CREATED event")
    void shouldSuccessfullyCreateBookingFromValidHeldReservation() {
        String key = UUID.randomUUID().toString();
        CreateBookingRequest request = new CreateBookingRequest(validHeldReservation.getId(), key);

        when(userRepository.findByEmail("alice@mail.com")).thenReturn(Optional.of(customer));
        when(bookingRepository.findByIdempotencyKey(key)).thenReturn(Optional.empty());
        when(bookingRepository.findByReservationId(validHeldReservation.getId())).thenReturn(Optional.empty());
        when(reservationRepository.findByIdWithDetails(validHeldReservation.getId())).thenReturn(Optional.of(validHeldReservation));
        when(bookingRepository.saveAndFlush(any(Booking.class))).thenAnswer(invocation -> {
            Booking b = invocation.getArgument(0);
            b.setId(777L);
            return b;
        });

        BookingResponse response = bookingService.createBooking(request, customerAuth);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(777L);
        assertThat(response.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(response.totalAmount()).isEqualByComparingTo(BigDecimal.valueOf(500.00).setScale(2, RoundingMode.HALF_UP));
        assertThat(response.seats()).hasSize(2);
        assertThat(response.bookingReference()).startsWith("BKG-");

        // Verify booking_events audit trail record was saved
        ArgumentCaptor<BookingEvent> eventCaptor = ArgumentCaptor.forClass(BookingEvent.class);
        verify(bookingEventRepository, times(1)).save(eventCaptor.capture());
        BookingEvent savedEvent = eventCaptor.getValue();
        assertThat(savedEvent.getEventType()).isEqualTo("BOOKING_CREATED");
        assertThat(savedEvent.getCreatedBy()).isEqualTo("alice@mail.com");
        assertThat(savedEvent.getPayload()).contains("PENDING_PAYMENT");
    }

    @Test
    @DisplayName("2. Idempotent replay: Returns existing booking without creating duplicate rows")
    void shouldReturnExistingBookingOnIdempotencyReplay() {
        String key = "repeat-key-123";
        CreateBookingRequest request = new CreateBookingRequest(validHeldReservation.getId(), key);

        Booking existing = Booking.builder()
                .id(888L)
                .bookingReference("BKG-EXISTING")
                .idempotencyKey(key)
                .user(customer)
                .show(show)
                .reservation(validHeldReservation)
                .totalAmount(BigDecimal.valueOf(500.00))
                .status(BookingStatus.PENDING_PAYMENT)
                .build();

        when(userRepository.findByEmail("alice@mail.com")).thenReturn(Optional.of(customer));
        when(bookingRepository.findByIdempotencyKey(key)).thenReturn(Optional.of(existing));

        BookingResponse response = bookingService.createBooking(request, customerAuth);

        assertThat(response.id()).isEqualTo(888L);
        assertThat(response.bookingReference()).isEqualTo("BKG-EXISTING");

        verify(bookingRepository, never()).save(any());
        verify(bookingEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("3. Security: Rejects booking creation when caller does not own the reservation (403 Forbidden)")
    void shouldRejectBookingWhenCallerDoesNotOwnReservation() {
        CreateBookingRequest request = new CreateBookingRequest(validHeldReservation.getId(), UUID.randomUUID().toString());

        when(userRepository.findByEmail("bob@mail.com")).thenReturn(Optional.of(otherCustomer));
        when(bookingRepository.findByIdempotencyKey(any())).thenReturn(Optional.empty());
        when(bookingRepository.findByReservationId(any())).thenReturn(Optional.empty());
        when(reservationRepository.findByIdWithDetails(validHeldReservation.getId())).thenReturn(Optional.of(validHeldReservation));

        assertThatThrownBy(() -> bookingService.createBooking(request, otherCustomerAuth))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("not authorized to create a booking for this reservation");

        verify(bookingRepository, never()).save(any());
    }

    @Test
    @DisplayName("4. Validation: Rejects booking creation when reservation is not in HELD status (409 Conflict)")
    void shouldRejectBookingWhenReservationIsNotHeld() {
        validHeldReservation.setStatus(ReservationStatus.EXPIRED);
        CreateBookingRequest request = new CreateBookingRequest(validHeldReservation.getId(), UUID.randomUUID().toString());

        when(userRepository.findByEmail("alice@mail.com")).thenReturn(Optional.of(customer));
        when(bookingRepository.findByIdempotencyKey(any())).thenReturn(Optional.empty());
        when(bookingRepository.findByReservationId(any())).thenReturn(Optional.empty());
        when(reservationRepository.findByIdWithDetails(validHeldReservation.getId())).thenReturn(Optional.of(validHeldReservation));

        assertThatThrownBy(() -> bookingService.createBooking(request, customerAuth))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Cannot create booking for reservation in status: EXPIRED");

        verify(bookingRepository, never()).save(any());
    }

    @Test
    @DisplayName("5. Validation: Rejects booking creation when reservation hold has expired (409 Conflict)")
    void shouldRejectBookingWhenReservationHoldHasExpired() {
        validHeldReservation.setExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        CreateBookingRequest request = new CreateBookingRequest(validHeldReservation.getId(), UUID.randomUUID().toString());

        when(userRepository.findByEmail("alice@mail.com")).thenReturn(Optional.of(customer));
        when(bookingRepository.findByIdempotencyKey(any())).thenReturn(Optional.empty());
        when(bookingRepository.findByReservationId(any())).thenReturn(Optional.empty());
        when(reservationRepository.findByIdWithDetails(validHeldReservation.getId())).thenReturn(Optional.of(validHeldReservation));

        assertThatThrownBy(() -> bookingService.createBooking(request, customerAuth))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Reservation hold has expired at");

        verify(bookingRepository, never()).save(any());
    }

    @Test
    @DisplayName("6. Security: Rejects unauthorized customer from reading another customer's booking by ID (403 Forbidden)")
    void shouldRejectUnauthorizedCustomerFromViewingOtherBooking() {
        Booking booking = Booking.builder()
                .id(100L)
                .bookingReference("BKG-ALICE")
                .idempotencyKey("k1")
                .user(customer)
                .show(show)
                .reservation(validHeldReservation)
                .totalAmount(BigDecimal.valueOf(500.00))
                .status(BookingStatus.PENDING_PAYMENT)
                .build();

        when(bookingRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(booking));

        assertThatThrownBy(() -> bookingService.getBookingById(100L, otherCustomerAuth))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("not authorized to view this booking");
    }

    @Test
    @DisplayName("7. Admin Privilege: Allows admin to read any customer's booking")
    void shouldAllowAdminToViewAnyBooking() {
        Booking booking = Booking.builder()
                .id(100L)
                .bookingReference("BKG-ALICE")
                .idempotencyKey("k1")
                .user(customer)
                .show(show)
                .reservation(validHeldReservation)
                .totalAmount(BigDecimal.valueOf(500.00))
                .status(BookingStatus.PENDING_PAYMENT)
                .build();

        when(bookingRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(booking));

        BookingResponse response = bookingService.getBookingById(100L, adminAuth);
        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(100L);
    }

    @Test
    @DisplayName("8. State Transition: Rejects illegal state transition via centralized StateTransitionEnforcer")
    void shouldRejectIllegalBookingStateTransition() {
        Booking booking = Booking.builder()
                .id(100L)
                .status(BookingStatus.CONFIRMED)
                .build();

        // CONFIRMED cannot transition back to PENDING_PAYMENT or EXPIRED
        assertThatThrownBy(() -> booking.transitionTo(BookingStatus.PENDING_PAYMENT))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Illegal booking state transition from 'CONFIRMED' to 'PENDING_PAYMENT'");
    }

    @Test
    @DisplayName("9. Pagination: getMyBookings returns paginated results for authenticated caller")
    void shouldReturnPaginatedBookingsForCaller() {
        when(userRepository.findByEmail("alice@mail.com")).thenReturn(Optional.of(customer));

        Booking b1 = Booking.builder().id(1L).bookingReference("BKG-1").user(customer).show(show).reservation(validHeldReservation).totalAmount(BigDecimal.valueOf(500.00)).status(BookingStatus.PENDING_PAYMENT).build();
        Pageable pageable = PageRequest.of(0, 5);
        Page<Booking> page = new PageImpl<>(List.of(b1), pageable, 1);

        when(bookingRepository.findByUserIdWithDetails(eq(1L), eq(pageable))).thenReturn(page);

        Page<BookingResponse> result = bookingService.getMyBookings(pageable, customerAuth);
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getContent().get(0).bookingReference()).isEqualTo("BKG-1");
    }
}
