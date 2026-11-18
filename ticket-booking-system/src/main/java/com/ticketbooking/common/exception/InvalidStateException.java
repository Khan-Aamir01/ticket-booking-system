package com.ticketbooking.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an operation is requested on an entity whose current lifecycle state does not permit the transition
 * (e.g. attempting to confirm an EXPIRED reservation, or cancelling an already CANCELLED booking).
 * Maps to HTTP 409 CONFLICT.
 */
public class InvalidStateException extends BaseException {

    public static final String DEFAULT_CODE = "INVALID_STATE";

    public InvalidStateException(String message) {
        super(message, HttpStatus.CONFLICT, DEFAULT_CODE);
    }

    public InvalidStateException(String entityName, Object id, String currentState, String attemptedAction) {
        super("Cannot perform '%s' on %s '%s' because its current state is '%s'"
                .formatted(attemptedAction, entityName, id, currentState),
              HttpStatus.CONFLICT,
              DEFAULT_CODE);
    }
}
