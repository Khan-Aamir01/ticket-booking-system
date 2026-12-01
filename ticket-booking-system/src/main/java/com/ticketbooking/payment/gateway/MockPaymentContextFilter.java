package com.ticketbooking.payment.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Extracts optional mock simulation headers (X-Mock-Payment-*) on incoming HTTP requests
 * so integration tests, curl, and Postman can exercise failure, delay, lost-response, and duplicate-callback
 * scenarios without altering production domain DTOs.
 */
@Slf4j
@Component
public class MockPaymentContextFilter extends OncePerRequestFilter {

    public static final String HEADER_MODE = "X-Mock-Payment-Mode";
    public static final String HEADER_DELAY_MS = "X-Mock-Payment-Delay-Ms";
    public static final String HEADER_DUPLICATE_CALLBACK = "X-Mock-Payment-Duplicate-Callback";
    public static final String HEADER_FAILURE_REASON = "X-Mock-Payment-Failure-Reason";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            String modeHeader = request.getHeader(HEADER_MODE);
            String delayHeader = request.getHeader(HEADER_DELAY_MS);
            String dupHeader = request.getHeader(HEADER_DUPLICATE_CALLBACK);
            String reasonHeader = request.getHeader(HEADER_FAILURE_REASON);

            if (modeHeader != null || delayHeader != null || dupHeader != null || reasonHeader != null) {
                MockPaymentGateway.SimulationMode mode = null;
                if (modeHeader != null && !modeHeader.isBlank()) {
                    try {
                        mode = MockPaymentGateway.SimulationMode.valueOf(modeHeader.trim().toUpperCase());
                    } catch (IllegalArgumentException ex) {
                        log.warn("Ignoring unrecognized {} header value '{}'", HEADER_MODE, modeHeader);
                    }
                }

                Long delayMs = null;
                if (delayHeader != null && !delayHeader.isBlank()) {
                    try {
                        delayMs = Math.max(0L, Long.parseLong(delayHeader.trim()));
                    } catch (NumberFormatException ex) {
                        log.warn("Ignoring invalid {} header value '{}'", HEADER_DELAY_MS, delayHeader);
                    }
                }

                Boolean duplicateCallback = null;
                if (dupHeader != null && !dupHeader.isBlank()) {
                    duplicateCallback = Boolean.parseBoolean(dupHeader.trim());
                }

                MockPaymentContextHolder.set(new MockPaymentContextHolder.OverrideConfig(
                        mode,
                        delayMs,
                        duplicateCallback,
                        reasonHeader
                ));
            }

            filterChain.doFilter(request, response);
        } finally {
            MockPaymentContextHolder.clear();
        }
    }
}
