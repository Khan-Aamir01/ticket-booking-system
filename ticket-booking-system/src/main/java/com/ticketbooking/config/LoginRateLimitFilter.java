package com.ticketbooking.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketbooking.common.response.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window in-memory rate limiter protecting authentication endpoints
 * ({@code POST /api/auth/login} and {@code POST /api/auth/refresh}) from brute-force attacks.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginRateLimitFilter extends OncePerRequestFilter {

    private final ObjectMapper objectMapper;

    @Value("${security.rate-limit.login.enabled:true}")
    private boolean enabled;

    @Value("${security.rate-limit.login.max-attempts:5}")
    private int maxAttempts;

    @Value("${security.rate-limit.login.window-seconds:60}")
    private long windowSeconds;

    private final Map<String, Deque<Instant>> requestTimestampsByClient = new ConcurrentHashMap<>();

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!enabled || !HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        return !"/api/auth/login".equals(uri) && !"/api/auth/refresh".equals(uri);
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {
        String clientKey = resolveClientKey(request);
        Instant now = Instant.now();
        Instant windowStart = now.minusSeconds(Math.max(1L, windowSeconds));

        Deque<Instant> timestamps = requestTimestampsByClient.computeIfAbsent(clientKey, k -> new ArrayDeque<>());
        boolean allowed;
        long retryAfterSeconds = Math.max(1L, windowSeconds);

        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(windowStart)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= Math.max(1, maxAttempts)) {
                allowed = false;
                Instant oldest = timestamps.peekFirst();
                if (oldest != null) {
                    long remaining = windowSeconds - (now.getEpochSecond() - oldest.getEpochSecond());
                    retryAfterSeconds = Math.max(1L, remaining);
                }
            } else {
                timestamps.addLast(now);
                allowed = true;
            }
        }

        if (!allowed) {
            log.warn("Rate limit exceeded on {} for clientKey={}", request.getRequestURI(), clientKey);
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));

            ApiError apiError = ApiError.of(
                    HttpStatus.TOO_MANY_REQUESTS.value(),
                    "RATE_LIMIT_EXCEEDED",
                    "Too many authentication attempts. Please retry after " + retryAfterSeconds + " seconds.",
                    request.getRequestURI()
            );
            response.getWriter().write(objectMapper.writeValueAsString(apiError));
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String resolveClientKey(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        return (ip != null && !ip.isBlank()) ? ip : "unknown";
    }

    public void resetBuckets() {
        requestTimestampsByClient.clear();
    }
}
