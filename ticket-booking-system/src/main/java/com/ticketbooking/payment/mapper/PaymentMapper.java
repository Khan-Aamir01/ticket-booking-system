package com.ticketbooking.payment.mapper;

import com.ticketbooking.payment.dto.PaymentEventResponse;
import com.ticketbooking.payment.dto.PaymentResponse;
import com.ticketbooking.payment.entity.Payment;
import com.ticketbooking.payment.entity.PaymentEvent;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * Maps Payment and PaymentEvent entities to response DTOs.
 */
@Component
public class PaymentMapper {

    public PaymentResponse toResponse(Payment payment, List<PaymentEvent> events, boolean duplicateCallbackIgnored) {
        if (payment == null) {
            return null;
        }

        List<PaymentEventResponse> eventDtos = events != null
                ? events.stream().map(this::toEventResponse).toList()
                : Collections.emptyList();

        Long bookingId = payment.getBooking() != null ? payment.getBooking().getId() : null;
        String bookingReference = payment.getBooking() != null ? payment.getBooking().getBookingReference() : null;
        String bookingStatus = payment.getBooking() != null && payment.getBooking().getStatus() != null
                ? payment.getBooking().getStatus().name()
                : null;
        Long reservationId = payment.getReservation() != null ? payment.getReservation().getId() : null;
        Long userId = payment.getUser() != null ? payment.getUser().getId() : null;

        return new PaymentResponse(
                payment.getId(),
                payment.getTransactionReference(),
                payment.getIdempotencyKey(),
                bookingId,
                bookingReference,
                bookingStatus,
                reservationId,
                userId,
                payment.getAttemptNumber(),
                payment.getAmount(),
                payment.getCurrency(),
                payment.getPaymentMethod(),
                payment.getStatus(),
                payment.getGatewayProvider(),
                payment.getGatewayTransactionId(),
                payment.getGatewayResponse(),
                payment.getFailureReason(),
                payment.getCallbackReceivedAt(),
                duplicateCallbackIgnored,
                eventDtos,
                payment.getCreatedAt(),
                payment.getUpdatedAt()
        );
    }

    public PaymentEventResponse toEventResponse(PaymentEvent event) {
        if (event == null) {
            return null;
        }
        return new PaymentEventResponse(
                event.getId(),
                event.getEventType(),
                event.getFromStatus(),
                event.getToStatus(),
                event.getPayload(),
                event.getCreatedAt(),
                event.getCreatedBy()
        );
    }
}
