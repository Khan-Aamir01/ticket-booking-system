package com.ticketbooking.common.exception;

import com.ticketbooking.common.response.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Centralized exception translator for the entire modular monolith.
 * Intercepts uncaught exceptions originating in controllers or services,
 * maps them to precise HTTP status codes, and returns standardized ApiError JSON envelopes.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * Handles all custom domain exceptions inheriting from BaseException:
     * - ResourceNotFoundException   -> 404 NOT_FOUND
     * - DuplicateResourceException  -> 409 CONFLICT
     * - SeatUnavailableException    -> 409 CONFLICT
     * - InvalidStateException       -> 409 CONFLICT
     */
    @ExceptionHandler(BaseException.class)
    public ResponseEntity<ApiError> handleBaseException(BaseException ex, HttpServletRequest request) {
        log.warn("Domain exception occurred: [{}] {} (URI: {})", ex.getCode(), ex.getMessage(), request.getRequestURI());
        ApiError apiError = ApiError.of(
                ex.getStatus().value(),
                ex.getCode(),
                ex.getMessage(),
                request.getRequestURI()
        );
        return ResponseEntity.status(ex.getStatus()).body(apiError);
    }

    /**
     * Handles validation errors raised when @Valid or @Validated fails on a @RequestBody DTO.
     * Maps to HTTP 400 BAD_REQUEST with granular field error details.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> fieldErrors = new HashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(fieldError.getField(), fieldError.getDefaultMessage());
        }

        log.warn("Request body validation failed for {} ({} error(s)): {}", request.getRequestURI(), fieldErrors.size(), fieldErrors);

        ApiError apiError = ApiError.of(
                HttpStatus.BAD_REQUEST.value(),
                "VALIDATION_FAILED",
                "Input validation failed for one or more fields",
                request.getRequestURI(),
                fieldErrors
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(apiError);
    }

    /**
     * Handles constraint violations raised when @Validated fails on path variables or query parameters.
     * Maps to HTTP 400 BAD_REQUEST.
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiError> handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
        Map<String, String> fieldErrors = ex.getConstraintViolations().stream()
                .collect(Collectors.toMap(
                        violation -> violation.getPropertyPath().toString(),
                        ConstraintViolation::getMessage,
                        (existing, replacement) -> existing
                ));

        log.warn("URI parameter validation failed for {}: {}", request.getRequestURI(), fieldErrors);

        ApiError apiError = ApiError.of(
                HttpStatus.BAD_REQUEST.value(),
                "VALIDATION_FAILED",
                "Constraint validation failed on request parameter(s)",
                request.getRequestURI(),
                fieldErrors
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(apiError);
    }

    /**
     * Handles malformed JSON payloads or invalid enum values.
     * Maps to HTTP 400 BAD_REQUEST.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleHttpMessageNotReadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        log.warn("Malformed HTTP request body for URI {}: {}", request.getRequestURI(), ex.getMessage());
        ApiError apiError = ApiError.of(
                HttpStatus.BAD_REQUEST.value(),
                "MALFORMED_REQUEST",
                "Failed to parse request body: invalid JSON format or unrecognized field type",
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(apiError);
    }

    /**
     * Handles concurrency collisions detected via JPA @Version optimistic locking.
     * Maps to HTTP 409 CONFLICT.
     */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ApiError> handleOptimisticLockFailure(ObjectOptimisticLockingFailureException ex, HttpServletRequest request) {
        log.warn("Optimistic locking conflict on URI {}: {}", request.getRequestURI(), ex.getMessage());
        ApiError apiError = ApiError.of(
                HttpStatus.CONFLICT.value(),
                "CONCURRENT_MODIFICATION_CONFLICT",
                "The requested resource was modified concurrently by another transaction. Please refresh and retry.",
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.CONFLICT).body(apiError);
    }

    /**
     * Handles authentication failures caused by invalid credentials during login.
     * Maps to HTTP 401 UNAUTHORIZED.
     */
    @ExceptionHandler(org.springframework.security.authentication.BadCredentialsException.class)
    public ResponseEntity<ApiError> handleBadCredentials(org.springframework.security.authentication.BadCredentialsException ex, HttpServletRequest request) {
        log.warn("Authentication failed for URI {}: invalid credentials", request.getRequestURI());
        ApiError apiError = ApiError.of(
                HttpStatus.UNAUTHORIZED.value(),
                "INVALID_CREDENTIALS",
                "Invalid email or password",
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(apiError);
    }

    /**
     * Handles all other Spring Security AuthenticationExceptions (e.g., disabled/locked account,
     * invalid refresh token) consistently with HTTP 401 UNAUTHORIZED.
     */
    @ExceptionHandler(org.springframework.security.core.AuthenticationException.class)
    public ResponseEntity<ApiError> handleAuthenticationException(
            org.springframework.security.core.AuthenticationException ex,
            HttpServletRequest request
    ) {
        log.warn("Authentication rejected for URI {}: {}", request.getRequestURI(), ex.getMessage());
        ApiError apiError = ApiError.of(
                HttpStatus.UNAUTHORIZED.value(),
                "UNAUTHORIZED",
                "Authentication failed: " + ex.getMessage(),
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(apiError);
    }

    /**
     * Handles authorization failures triggered by method-level security (@PreAuthorize).
     * Maps to HTTP 403 FORBIDDEN.
     */
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(org.springframework.security.access.AccessDeniedException ex, HttpServletRequest request) {
        log.warn("Access denied on URI {}: {}", request.getRequestURI(), ex.getMessage());
        String message = (ex.getMessage() != null && !ex.getMessage().isBlank() && !ex.getMessage().equals("Access Denied"))
                ? ex.getMessage()
                : "Access Denied: You do not have permission to perform this action";
        ApiError apiError = ApiError.of(
                HttpStatus.FORBIDDEN.value(),
                "ACCESS_DENIED",
                message,
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(apiError);
    }

    /**
     * Handles invalid business arguments, such as unwhitelisted sort fields or invalid query parameters.
     * Maps to HTTP 400 BAD_REQUEST.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleIllegalArgumentException(IllegalArgumentException ex, HttpServletRequest request) {
        log.warn("Illegal argument on URI {}: {}", request.getRequestURI(), ex.getMessage());
        ApiError apiError = ApiError.of(
                HttpStatus.BAD_REQUEST.value(),
                "INVALID_ARGUMENT",
                ex.getMessage(),
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(apiError);
    }

    /**
     * Fallback handler for all unexpected or uncaught system exceptions.
     * Maps to HTTP 500 INTERNAL_SERVER_ERROR.
     * Logs the full exception stack trace while sanitizing the response returned to the client.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleGenericException(Exception ex, HttpServletRequest request) {
        log.error("Unhandled server exception occurred while processing request to URI: {}", request.getRequestURI(), ex);
        ApiError apiError = ApiError.of(
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                "INTERNAL_SERVER_ERROR",
                "An unexpected internal error occurred. Please contact support or try again later.",
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(apiError);
    }
}
