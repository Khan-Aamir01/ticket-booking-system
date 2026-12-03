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
import com.ticketbooking.common.util.LogMaskingUtils;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationSeat;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

/**
 * Service orchestrating customer booking orders and state lifecycle events.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookingService {

    private final BookingRepository bookingRepository;
    private final BookingEventRepository bookingEventRepository;
    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;
    private final BookingMapper bookingMapper;
    private final ObjectMapper objectMapper;

    /**
     * Creates a new booking order from a valid HELD reservation owned by the caller.
     * Computes the total with BigDecimal from show pricing and records the initial state event.
     */
    @Transactional
    public BookingResponse createBooking(CreateBookingRequest request, Authentication authentication) {
        String email = authentication.getName();
        User caller = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", email));

        // 1. Check Idempotency by key
        Optional<Booking> existingByKey = bookingRepository.findByIdempotencyKey(request.idempotencyKey());
        if (existingByKey.isPresent()) {
            Booking booking = existingByKey.get();
            validateOwnershipOrAdmin(booking, authentication);
            log.info("Idempotent replay: Returning existing booking {} for key {}", booking.getId(), request.idempotencyKey());
            return bookingMapper.toResponse(booking);
        }

        // 2. Check Idempotency by reservation_id
        Optional<Booking> existingByRes = bookingRepository.findByReservationId(request.reservationId());
        if (existingByRes.isPresent()) {
            Booking booking = existingByRes.get();
            validateOwnershipOrAdmin(booking, authentication);
            log.info("Idempotent replay: Returning existing booking {} for reservation {}", booking.getId(), request.reservationId());
            return bookingMapper.toResponse(booking);
        }

        // 3. Load Reservation with details
        Reservation reservation = reservationRepository.findByIdWithDetails(request.reservationId())
                .orElseThrow(() -> new ResourceNotFoundException("Reservation", request.reservationId()));

        // 4. Validate Reservation Ownership (caller must own the reservation or be ADMIN)
        boolean isOwner = Objects.equals(reservation.getUser().getId(), caller.getId());
        boolean isAdmin = isAdmin(authentication);
        if (!isOwner && !isAdmin) {
            log.warn("Access denied: User {} attempted to create booking for reservation {} owned by user {}",
                    caller.getId(), reservation.getId(), reservation.getUser().getId());
            throw new AccessDeniedException("You are not authorized to create a booking for this reservation");
        }

        // 5. Validate Reservation Status (must be HELD)
        if (reservation.getStatus() != ReservationStatus.HELD) {
            throw new InvalidStateException("Cannot create booking for reservation in status: " + reservation.getStatus()
                    + ". Only actively HELD reservations can be booked.");
        }

        // 6. Validate Hold Expiration
        Instant now = Instant.now();
        if (reservation.getExpiresAt() != null && reservation.getExpiresAt().isBefore(now)) {
            throw new InvalidStateException("Reservation hold has expired at: " + reservation.getExpiresAt()
                    + " (current time: " + now + ")");
        }

        // 7. Compute total amount with BigDecimal from pricing
        BigDecimal totalAmount;
        if (reservation.getReservationSeats() != null && !reservation.getReservationSeats().isEmpty()) {
            totalAmount = reservation.getReservationSeats().stream()
                    .map(ReservationSeat::getPrice)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .setScale(2, RoundingMode.HALF_UP);
        } else if (reservation.getTotalAmount() != null) {
            totalAmount = reservation.getTotalAmount().setScale(2, RoundingMode.HALF_UP);
        } else {
            totalAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }

        // 8. Generate unique human-readable booking reference
        String bookingReference = generateBookingReference();

        // 9. Build Booking in PENDING_PAYMENT status
        Booking booking = Booking.builder()
                .bookingReference(bookingReference)
                .idempotencyKey(request.idempotencyKey())
                .user(reservation.getUser())
                .show(reservation.getShow())
                .reservation(reservation)
                .totalAmount(totalAmount)
                .status(BookingStatus.PENDING_PAYMENT)
                .bookingTime(now)
                .build();

        Booking savedBooking;
        try {
            savedBooking = bookingRepository.saveAndFlush(booking);
        } catch (DataIntegrityViolationException dive) {
            // Concurrent race condition: catch constraint violation and read the winner
            log.warn("Concurrent booking race detected on reservation {} / key {}. Reading winner.",
                    request.reservationId(), request.idempotencyKey());
            return bookingRepository.findByReservationId(request.reservationId())
                    .or(() -> bookingRepository.findByIdempotencyKey(request.idempotencyKey()))
                    .map(bookingMapper::toResponse)
                    .orElseThrow(() -> dive);
        }

        // 10. Record initial transition in booking_events
        recordBookingEvent(
                savedBooking,
                "BOOKING_CREATED",
                Map.of(
                        "bookingReference", savedBooking.getBookingReference(),
                        "status", savedBooking.getStatus().name(),
                        "totalAmount", savedBooking.getTotalAmount(),
                        "reservationId", reservation.getId(),
                        "showId", reservation.getShow().getId(),
                        "userId", reservation.getUser().getId(),
                        "seatCount", reservation.getReservationSeats() != null ? reservation.getReservationSeats().size() : 0
                ),
                email
        );

        log.info("Successfully created booking {} (ref: {}) for user {} in status {}",
                savedBooking.getId(), savedBooking.getBookingReference(), caller.getId(), savedBooking.getStatus());

        return bookingMapper.toResponse(savedBooking);
    }

    /**
     * Retrieves a booking by its database ID, enforcing customer isolation.
     */
    @Transactional(readOnly = true)
    public BookingResponse getBookingById(Long id, Authentication authentication) {
        Booking booking = bookingRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", id));

        validateOwnershipOrAdmin(booking, authentication);
        return bookingMapper.toResponse(booking);
    }

    /**
     * Retrieves paginated bookings belonging to the authenticated customer.
     */
    @Transactional(readOnly = true)
    public Page<BookingResponse> getMyBookings(Pageable pageable, Authentication authentication) {
        String email = authentication.getName();
        User caller = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", email));

        Page<Booking> page = bookingRepository.findByUserIdWithDetails(caller.getId(), pageable);
        return page.map(bookingMapper::toResponse);
    }

    /**
     * Executes a validated state transition on a Booking and logs an audit event.
     */
    @Transactional
    public BookingResponse transitionBookingStatus(
            Long bookingId,
            BookingStatus targetStatus,
            String eventType,
            Map<String, Object> details,
            String actorEmail
    ) {
        Booking booking = bookingRepository.findByIdWithDetails(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));

        BookingStatus oldStatus = booking.getStatus();
        booking.transitionTo(targetStatus);
        Booking saved = bookingRepository.saveAndFlush(booking);

        Map<String, Object> payload = new HashMap<>(details != null ? details : Map.of());
        payload.put("oldStatus", oldStatus.name());
        payload.put("newStatus", targetStatus.name());
        payload.put("bookingReference", saved.getBookingReference());
        payload.put("timestamp", Instant.now().toString());

        recordBookingEvent(saved, eventType, payload, actorEmail);

        log.info("Transitioned booking {} from {} to {} (event: {})", bookingId, oldStatus, targetStatus, eventType);
        return bookingMapper.toResponse(saved);
    }

    /**
     * Appends an immutable domain event to the booking_events table.
     */
    public void recordBookingEvent(Booking booking, String eventType, Object payloadData, String actor) {
        String jsonPayload;
        try {
            jsonPayload = objectMapper.writeValueAsString(payloadData);
        } catch (Exception e) {
            log.error("Failed to serialize booking event payload: ", e);
            jsonPayload = "{\"error\":\"Serialization error: " + e.getMessage() + "\"}";
        }

        BookingEvent event = BookingEvent.builder()
                .booking(booking)
                .eventType(eventType)
                .payload(jsonPayload)
                .createdAt(Instant.now())
                .createdBy(actor != null ? actor : "SYSTEM")
                .build();

        bookingEventRepository.save(event);
        log.debug("Recorded booking event '{}' for booking ID: {}", eventType, booking.getId());
    }

    private void validateOwnershipOrAdmin(Booking booking, Authentication authentication) {
        if (isAdmin(authentication)) {
            return;
        }
        String email = authentication.getName();
        if (booking.getUser() == null || !Objects.equals(booking.getUser().getEmail(), email)) {
            log.warn("Access denied on booking {}: principal {} is not owner",
                    booking.getId(), LogMaskingUtils.maskEmail(email));
            throw new AccessDeniedException("You are not authorized to view this booking");
        }
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_" + UserRole.ADMIN.name())
                        || a.getAuthority().equals(UserRole.ADMIN.name()));
    }

    private String generateBookingReference() {
        return "BKG-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }
}
