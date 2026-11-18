package com.ticketbooking.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an attempt is made to create a resource that violates a unique constraint or natural business key.
 * Maps to HTTP 409 CONFLICT.
 */
public class DuplicateResourceException extends BaseException {

    public static final String DEFAULT_CODE = "DUPLICATE_RESOURCE";

    public DuplicateResourceException(String message) {
        super(message, HttpStatus.CONFLICT, DEFAULT_CODE);
    }

    public DuplicateResourceException(String resourceName, String field, Object value) {
        super("%s already exists with %s '%s'".formatted(resourceName, field, value),
              HttpStatus.CONFLICT,
              DEFAULT_CODE);
    }
}
