package com.ticketbooking.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.booking.entity.Booking;
import com.ticketbooking.booking.entity.BookingStatus;
import com.ticketbooking.booking.repository.BookingRepository;
import com.ticketbooking.booking.service.BookingService;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest.CallbackStatus;
import com.ticketbooking.payment.dto.PaymentResponse;
import com.ticketbooking.payment.entity.Payment;
import com.ticketbooking.payment.entity.PaymentEvent;
import com.ticketbooking.payment.entity.PaymentMethod;
import com.ticketbooking.payment.entity.PaymentRefund;
import com.ticketbooking.payment.entity.PaymentRefundStatus;
import com.ticketbooking.payment.entity.PaymentStatus;
import com.ticketbooking.payment.gateway.MockPaymentGatewayProperties;
import com.ticketbooking.payment.gateway.PaymentGateway;
import com.ticketbooking.payment.gateway.PaymentGatewayRequest;
import com.ticketbooking.payment.gateway.PaymentGatewayResult;
import com.ticketbooking.payment.gateway.PaymentGatewayResult.GatewayOutcome;
import com.ticketbooking.payment.gateway.PaymentGatewayTimeoutException;
import com.ticketbooking.payment.gateway.PaymentRefundResult;
import com.ticketbooking.payment.mapper.PaymentMapper;
import com.ticketbooking.payment.repository.PaymentEventRepository;
import com.ticketbooking.payment.repository.PaymentRefundRepository;
import com.ticketbooking.payment.repository.PaymentRepository;
import com.ticketbooking.reservation.entity.Reservation;
import com.ticketbooking.reservation.entity.ReservationStatus;
import com.ticketbooking.reservation.repository.ReservationRepository;
import com.ticketbooking.reservation.repository.ReservationSeatRepository;
import com.ticketbooking.show.repository.ShowSeatRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Task 19 & 20: PaymentService Unit Tests (Conditional Updates, Retries, Idempotency & Callbacks)")
class PaymentServiceUnitTest {

    @Mock private PaymentRepository paymentRepository;
    @Mock private PaymentEventRepository paymentEventRepository;
    @Mock private PaymentRefundRepository paymentRefundRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private BookingService bookingService;
    @Mock private ReservationRepository reservationRepository;
    @Mock private ReservationSeatRepository reservationSeatRepository;
    @Mock private ShowSeatRepository showSeatRepository;
    @Mock private UserRepository userRepository;
    @Mock private PaymentGateway paymentGateway;
    @Mock private PlatformTransactionManager transactionManager;

    @Spy private PaymentMapper paymentMapper = new PaymentMapper();
    @Spy private ObjectMapper objectMapper = new ObjectMapper();
    @Spy private MockPaymentGatewayProperties mockProperties = new MockPaymentGatewayProperties();

    private PaymentService paymentService;

    private User customer;
    private User otherCustomer;
    private User admin;
    private Authentication customerAuth;
    private Authentication otherAuth;
    private Authentication adminAuth;
    private Reservation reservation;
    private Booking booking;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(
                paymentRepository, paymentEventRepository, paymentRefundRepository,
                bookingRepository, bookingService, reservationRepository,
                reservationSeatRepository, showSeatRepository, userRepository,
                paymentGateway, mockProperties, paymentMapper, objectMapper, transactionManager
        );

        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient().when(paymentGateway.getProviderName()).thenReturn("MOCK_GATEWAY");

        customer = User.builder().id(1L).email("alice@mail.com").role(UserRole.CUSTOMER).build();
        otherCustomer = User.builder().id(2L).email("bob@mail.com").role(UserRole.CUSTOMER).build();
        admin = User.builder().id(99L).email("admin@cinema.com").role(UserRole.ADMIN).build();

        customerAuth = new UsernamePasswordAuthenticationToken(customer.getEmail(), null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        otherAuth = new UsernamePasswordAuthenticationToken(otherCustomer.getEmail(), null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        adminAuth = new UsernamePasswordAuthenticationToken(admin.getEmail(), null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        reservation = Reservation.builder()
                .id(100L)
                .user(customer)
                .status(ReservationStatus.HELD)
                .expiresAt(Instant.now().plus(5, ChronoUnit.MINUTES))
                .totalAmount(BigDecimal.valueOf(500.00))
                .build();

        booking = Booking.builder()
                .id(200L)
                .bookingReference("BKG-TEST123456")
                .user(customer)
                .reservation(reservation)
                .status(BookingStatus.PENDING_PAYMENT)
                .totalAmount(BigDecimal.valueOf(500.00))
                .build();
    }

    @Test
    @DisplayName("1. initiatePayment calls PaymentGateway OUTSIDE any DB transaction and conditionally settles Payment + Reservation + Seats + Booking")
    void initiatePayment_success_executesGatewayOutsideTxAndConfirmsAllConditionally() {
        InitiatePaymentRequest request = new InitiatePaymentRequest(200L, PaymentMethod.CARD, "pay-key-1", "INR");

        when(userRepository.findByEmail(customer.getEmail())).thenReturn(Optional.of(customer));
        when(paymentRepository.findByIdempotencyKeyWithDetails("pay-key-1")).thenReturn(Optional.empty());
        when(bookingRepository.findByIdWithDetails(200L)).thenReturn(Optional.of(booking));
        when(paymentRepository.existsByBookingIdAndStatus(200L, PaymentStatus.SUCCESS)).thenReturn(false);
        when(paymentRepository.countByBookingId(200L)).thenReturn(0L);

        AtomicLong idGen = new AtomicLong(500L);
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) p.setId(idGen.getAndIncrement());
            return p;
        });

        AtomicBoolean txActiveDuringGateway = new AtomicBoolean(true);
        when(paymentGateway.initiatePayment(any(PaymentGatewayRequest.class))).thenAnswer(inv -> {
            txActiveDuringGateway.set(TransactionSynchronizationManager.isActualTransactionActive());
            return new PaymentGatewayResult(
                    GatewayOutcome.SUCCESS, "MOCK-GTW-999", "Captured", null, "{\"status\":\"CAPTURED\"}", 12L, false);
        });

        Payment initiated = Payment.builder()
                .id(500L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-ABC123").idempotencyKey("pay-key-1")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.INITIATED).gatewayProvider("MOCK_GATEWAY")
                .build();
        Payment settled = Payment.builder()
                .id(500L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-ABC123").idempotencyKey("pay-key-1")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.SUCCESS).gatewayProvider("MOCK_GATEWAY")
                .build();

        when(paymentRepository.findByIdWithDetails(500L)).thenReturn(Optional.of(initiated), Optional.of(settled));
        when(paymentRepository.confirmPaymentConditionally(eq(500L), any(Instant.class))).thenReturn(1);
        when(reservationRepository.confirmReservationConditionally(eq(100L), any(Instant.class))).thenReturn(1);
        when(reservationSeatRepository.countByReservationId(100L)).thenReturn(2L);
        when(showSeatRepository.bookSeatsForConfirmedReservation(eq(100L), any(Instant.class))).thenReturn(2);
        when(bookingRepository.confirmBookingConditionally(eq(200L), any(Instant.class))).thenReturn(1);

        PaymentResponse response = paymentService.initiatePayment(request, customerAuth);

        assertThat(txActiveDuringGateway.get()).isFalse();
        assertThat(response.status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(response.attemptNumber()).isEqualTo(1);

        verify(paymentRepository).confirmPaymentConditionally(eq(500L), any(Instant.class));
        verify(reservationRepository).confirmReservationConditionally(eq(100L), any(Instant.class));
        verify(showSeatRepository).bookSeatsForConfirmedReservation(eq(100L), any(Instant.class));
        verify(bookingRepository).confirmBookingConditionally(eq(200L), any(Instant.class));
        verify(bookingService).recordBookingEvent(eq(booking), eq("BOOKING_CONFIRMED"), any(), eq(customer.getEmail()));
        verify(paymentEventRepository, atLeast(2)).save(any(PaymentEvent.class));
    }

    @Test
    @DisplayName("2. Gateway FAILURE leaves Booking in PENDING_PAYMENT so subsequent try creates new attempt row")
    void initiatePayment_failure_leavesBookingPendingPaymentForRetry() {
        InitiatePaymentRequest req1 = new InitiatePaymentRequest(200L, PaymentMethod.CARD, "pay-fail-1", "INR");

        when(userRepository.findByEmail(customer.getEmail())).thenReturn(Optional.of(customer));
        when(paymentRepository.findByIdempotencyKeyWithDetails("pay-fail-1")).thenReturn(Optional.empty());
        when(bookingRepository.findByIdWithDetails(200L)).thenReturn(Optional.of(booking));
        when(paymentRepository.existsByBookingIdAndStatus(200L, PaymentStatus.SUCCESS)).thenReturn(false);
        when(paymentRepository.countByBookingId(200L)).thenReturn(0L);

        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) p.setId(501L);
            return p;
        });

        when(paymentGateway.initiatePayment(any())).thenReturn(
                new PaymentGatewayResult(GatewayOutcome.FAILED, "MOCK-GTW-DECLINE", "Declined", "Insufficient funds", "{}", 5L, false)
        );

        Payment attempt1 = Payment.builder()
                .id(501L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-TRY1").idempotencyKey("pay-fail-1")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.INITIATED).gatewayProvider("MOCK_GATEWAY")
                .build();
        Payment failedAttempt = Payment.builder()
                .id(501L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-TRY1").idempotencyKey("pay-fail-1")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.FAILED)
                .failureReason("Insufficient funds").gatewayProvider("MOCK_GATEWAY")
                .build();

        when(paymentRepository.findByIdWithDetails(501L)).thenReturn(Optional.of(attempt1), Optional.of(failedAttempt));
        when(paymentRepository.failPaymentConditionally(eq(501L), eq("Insufficient funds"), any(Instant.class))).thenReturn(1);

        PaymentResponse response = paymentService.initiatePayment(req1, customerAuth);

        assertThat(response.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(response.failureReason()).isEqualTo("Insufficient funds");
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(reservationRepository, never()).confirmReservationConditionally(any(), any());
    }

    @Test
    @DisplayName("3. Gateway LOST_RESPONSE transitions Payment to PENDING awaiting webhook callback")
    void initiatePayment_lostResponse_transitionsToPendingAwaitingCallback() {
        InitiatePaymentRequest req = new InitiatePaymentRequest(200L, PaymentMethod.UPI, "pay-lost-1", "INR");

        when(userRepository.findByEmail(customer.getEmail())).thenReturn(Optional.of(customer));
        when(paymentRepository.findByIdempotencyKeyWithDetails("pay-lost-1")).thenReturn(Optional.empty());
        when(bookingRepository.findByIdWithDetails(200L)).thenReturn(Optional.of(booking));
        when(paymentRepository.existsByBookingIdAndStatus(200L, PaymentStatus.SUCCESS)).thenReturn(false);
        when(paymentRepository.countByBookingId(200L)).thenReturn(0L);

        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) p.setId(502L);
            return p;
        });

        when(paymentGateway.initiatePayment(any())).thenThrow(new PaymentGatewayTimeoutException("Connection reset"));

        Payment initiated = Payment.builder()
                .id(502L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-LOST1").idempotencyKey("pay-lost-1")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.UPI).status(PaymentStatus.INITIATED).gatewayProvider("MOCK_GATEWAY")
                .build();
        Payment pending = Payment.builder()
                .id(502L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-LOST1").idempotencyKey("pay-lost-1")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.UPI).status(PaymentStatus.PENDING)
                .failureReason("Gateway response lost / timed out").gatewayProvider("MOCK_GATEWAY")
                .build();

        when(paymentRepository.findByIdWithDetails(502L)).thenReturn(Optional.of(initiated), Optional.of(pending));
        when(paymentRepository.markPaymentPendingConditionally(eq(502L), contains("lost"), any(Instant.class))).thenReturn(1);

        PaymentResponse response = paymentService.initiatePayment(req, customerAuth);

        assertThat(response.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(response.failureReason()).contains("lost");
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);

        ArgumentCaptor<PaymentEvent> eventCaptor = ArgumentCaptor.forClass(PaymentEvent.class);
        verify(paymentEventRepository, atLeast(2)).save(eventCaptor.capture());
        assertThat(eventCaptor.getAllValues().stream().map(PaymentEvent::getEventType))
                .contains("PAYMENT_RESPONSE_LOST");
    }

    @Test
    @DisplayName("4. Idempotent replay returns original Payment without calling gateway again")
    void initiatePayment_idempotentReplay_skipsGateway() {
        Payment existing = Payment.builder()
                .id(503L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-REPLAY").idempotencyKey("dup-key")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.WALLET).status(PaymentStatus.SUCCESS).gatewayProvider("MOCK_GATEWAY")
                .build();

        when(userRepository.findByEmail(customer.getEmail())).thenReturn(Optional.of(customer));
        when(paymentRepository.findByIdempotencyKeyWithDetails("dup-key")).thenReturn(Optional.of(existing));
        when(paymentRepository.findByIdWithDetails(503L)).thenReturn(Optional.of(existing));

        PaymentResponse response = paymentService.initiatePayment(
                new InitiatePaymentRequest(200L, PaymentMethod.WALLET, "dup-key", "INR"), customerAuth);

        assertThat(response.id()).isEqualTo(503L);
        assertThat(response.transactionReference()).isEqualTo("TXN-REPLAY");
        verifyNoInteractions(paymentGateway);
    }

    @Test
    @DisplayName("5. Duplicate/concurrent SUCCESS callback when conditional UPDATE returns 0 is a no-op returning settled result")
    void processCallback_concurrentDuplicateWhenRowCountZero_returnsNoOp() {
        Payment pending = Payment.builder()
                .id(504L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-SETTLED").idempotencyKey("key-504")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.PENDING).gatewayProvider("MOCK_GATEWAY")
                .build();
        Payment settled = Payment.builder()
                .id(504L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-SETTLED").idempotencyKey("key-504")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.SUCCESS).gatewayProvider("MOCK_GATEWAY")
                .build();

        when(paymentRepository.findByIdWithDetails(504L)).thenReturn(Optional.of(pending), Optional.of(settled));
        // Simulate concurrent winner already committed before this thread's conditional UPDATE ran
        when(paymentRepository.confirmPaymentConditionally(eq(504L), any(Instant.class))).thenReturn(0);

        PaymentCallbackRequest cb = new PaymentCallbackRequest(
                CallbackStatus.SUCCESS, "TXN-SETTLED", "MOCK-GTW-1", null, "{}");

        PaymentResponse response = paymentService.processCallback(504L, cb, "GATEWAY_WEBHOOK");

        assertThat(response.status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(response.duplicateCallbackIgnored()).isTrue();
        verify(reservationRepository, never()).confirmReservationConditionally(any(), any());
        verify(showSeatRepository, never()).bookSeatsForConfirmedReservation(any(), any());
        verify(bookingRepository, never()).confirmBookingConditionally(any(), any());

        ArgumentCaptor<PaymentEvent> captor = ArgumentCaptor.forClass(PaymentEvent.class);
        verify(paymentEventRepository).save(captor.capture());
        assertThat(captor.getValue().getEventType()).isEqualTo("PAYMENT_DUPLICATE_CALLBACK");
    }

    @Test
    @DisplayName("6. Conflicting callback (FAILED after SUCCESS) is rejected by StateTransitionEnforcer (409)")
    void processCallback_conflictingStatusAfterSuccess_throwsInvalidState() {
        Payment alreadySettled = Payment.builder()
                .id(505L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-505").idempotencyKey("key-505")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.SUCCESS).gatewayProvider("MOCK_GATEWAY")
                .build();

        when(paymentRepository.findByIdWithDetails(505L)).thenReturn(Optional.of(alreadySettled));

        PaymentCallbackRequest conflicting = new PaymentCallbackRequest(
                CallbackStatus.FAILED, "TXN-505", "MOCK-GTW-1", "Late failure", "{}");

        assertThatThrownBy(() -> paymentService.processCallback(505L, conflicting, "WEBHOOK"))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Illegal payment state transition");
    }

    @Test
    @DisplayName("7. Payment vs Expiry race: if reservation expired before callback, marks REFUND_REQUIRED -> gateway refund -> REFUNDED & EXPIRED")
    void processCallback_whenReservationExpiredConcurrently_refundsPaymentAndExpiresBooking() {
        Payment pending = Payment.builder()
                .id(506L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-506").idempotencyKey("key-506")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.PENDING).gatewayProvider("MOCK_GATEWAY")
                .build();
        Payment refundRequired = Payment.builder()
                .id(506L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-506").idempotencyKey("key-506")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.REFUND_REQUIRED).gatewayProvider("MOCK_GATEWAY")
                .build();
        Payment refunded = Payment.builder()
                .id(506L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-506").idempotencyKey("key-506")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.REFUNDED).gatewayProvider("MOCK_GATEWAY")
                .build();

        Reservation expiredRes = Reservation.builder().id(100L).status(ReservationStatus.EXPIRED).build();

        when(paymentRepository.findByIdWithDetails(506L))
                .thenReturn(Optional.of(pending), Optional.of(pending), Optional.of(refundRequired), Optional.of(refundRequired), Optional.of(refunded));
        when(paymentRepository.confirmPaymentConditionally(eq(506L), any())).thenReturn(1);
        when(reservationRepository.confirmReservationConditionally(eq(100L), any())).thenReturn(0);
        when(reservationRepository.findById(100L)).thenReturn(Optional.of(expiredRes));
        when(paymentRepository.markPaymentRefundRequiredConditionally(eq(506L), anyString(), any())).thenReturn(1);
        when(paymentRepository.refundPaymentConditionally(eq(506L), anyString(), any())).thenReturn(1);
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(bookingRepository.expireBookingConditionally(eq(200L), any())).thenReturn(1);
        when(bookingRepository.findByIdWithDetails(200L)).thenReturn(Optional.of(booking));
        when(paymentRefundRepository.saveAndFlush(any(PaymentRefund.class))).thenAnswer(inv -> {
            PaymentRefund r = inv.getArgument(0);
            if (r.getId() == null) r.setId(900L);
            return r;
        });
        when(paymentRefundRepository.findById(900L)).thenAnswer(inv -> Optional.of(
                PaymentRefund.builder().id(900L).refundReference("RFD-TEST").payment(refundRequired)
                        .booking(booking).amount(BigDecimal.valueOf(500)).currency("INR")
                        .reason("Expired").status(PaymentRefundStatus.PENDING).gatewayProvider("MOCK_GATEWAY").build()
        ));
        when(paymentGateway.refundPayment(any())).thenReturn(
                new PaymentRefundResult(true, "MOCK-RFD-900", null, "{\"status\":\"REFUNDED\"}")
        );

        PaymentCallbackRequest cb = new PaymentCallbackRequest(
                CallbackStatus.SUCCESS, "TXN-506", "MOCK-GTW-506", null, "{}");

        assertThatThrownBy(() -> paymentService.processCallback(506L, cb, "WEBHOOK"))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("refund required");

        verify(paymentRepository).markPaymentRefundRequiredConditionally(eq(506L), anyString(), any());
        verify(paymentGateway).refundPayment(any());
        verify(paymentRepository).refundPaymentConditionally(eq(506L), anyString(), any());
        verify(bookingRepository).expireBookingConditionally(eq(200L), any());
        verify(showSeatRepository, never()).bookSeatsForConfirmedReservation(any(), any());
    }

    @Test
    @DisplayName("8. Security: getPaymentById blocks another customer (403) and allows Admin (200)")
    void getPaymentById_enforcesCustomerIsolation() {
        Payment payment = Payment.builder()
                .id(507L).booking(booking).reservation(reservation).user(customer)
                .transactionReference("TXN-507").idempotencyKey("key-507")
                .attemptNumber(1).amount(BigDecimal.valueOf(500.00)).currency("INR")
                .paymentMethod(PaymentMethod.CARD).status(PaymentStatus.SUCCESS).gatewayProvider("MOCK_GATEWAY")
                .build();

        when(paymentRepository.findByIdWithDetails(507L)).thenReturn(Optional.of(payment));
        when(paymentEventRepository.findByPaymentIdOrderByCreatedAtAsc(507L)).thenReturn(List.of());

        assertThatThrownBy(() -> paymentService.getPaymentById(507L, otherAuth))
                .isInstanceOf(AccessDeniedException.class);

        PaymentResponse adminResp = paymentService.getPaymentById(507L, adminAuth);
        assertThat(adminResp.id()).isEqualTo(507L);
    }
}
