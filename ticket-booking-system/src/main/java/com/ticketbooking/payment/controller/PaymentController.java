package com.ticketbooking.payment.controller;

import com.ticketbooking.common.response.ApiResponse;
import com.ticketbooking.payment.dto.InitiatePaymentRequest;
import com.ticketbooking.payment.dto.PaymentCallbackRequest;
import com.ticketbooking.payment.dto.PaymentResponse;
import com.ticketbooking.payment.service.PaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST controller managing payment attempts, gateway callbacks, and payment status inquiries.
 */
@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @PostMapping("/initiate")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<PaymentResponse>> initiatePayment(
            @Valid @RequestBody InitiatePaymentRequest request,
            Authentication authentication
    ) {
        PaymentResponse response = paymentService.initiatePayment(request, authentication);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Payment attempt processed (status: " + response.status() + ")", response));
    }

    @PostMapping("/{paymentId}/callback")
    public ResponseEntity<ApiResponse<PaymentResponse>> handleCallback(
            @PathVariable Long paymentId,
            @Valid @RequestBody PaymentCallbackRequest request,
            Authentication authentication
    ) {
        String actor = (authentication != null) ? authentication.getName() : "GATEWAY_WEBHOOK";
        PaymentResponse response = paymentService.processCallback(paymentId, request, actor);
        String msg = response.duplicateCallbackIgnored()
                ? "Duplicate callback ignored idempotently; payment already in " + response.status()
                : "Payment callback processed (status: " + response.status() + ")";
        return ResponseEntity.ok(ApiResponse.success(msg, response));
    }

    @GetMapping("/{paymentId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<PaymentResponse>> getPaymentById(
            @PathVariable Long paymentId,
            Authentication authentication
    ) {
        PaymentResponse response = paymentService.getPaymentById(paymentId, authentication);
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @GetMapping("/booking/{bookingId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<List<PaymentResponse>>> getPaymentsByBookingId(
            @PathVariable Long bookingId,
            Authentication authentication
    ) {
        List<PaymentResponse> responses = paymentService.getPaymentsByBookingId(bookingId, authentication);
        return ResponseEntity.ok(ApiResponse.success(responses));
    }
}
