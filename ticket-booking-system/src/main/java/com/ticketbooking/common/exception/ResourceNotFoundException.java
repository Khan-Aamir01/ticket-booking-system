package com.ticketbooking.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an entity requested by ID or business key does not exist.
 * Maps to HTTP 404 NOT FOUND.
 */
public class ResourceNotFoundException extends BaseException {

    public static final String DEFAULT_CODE = "RESOURCE_NOT_FOUND";

    public ResourceNotFoundException(String message) {
        super(message, HttpStatus.NOT_FOUND, DEFAULT_CODE);
    }

    public ResourceNotFoundException(String resourceName, Object identifier) {
        super("%s with identifier '%s' was not found".formatted(resourceName, identifier),
              HttpStatus.NOT_FOUND,
              DEFAULT_CODE);
    }
}
