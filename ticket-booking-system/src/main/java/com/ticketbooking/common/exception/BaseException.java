package com.ticketbooking.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Base abstract unchecked exception for domain and business rule violations across the monolith.
 */
@Getter
public abstract class BaseException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    protected BaseException(String message, HttpStatus status, String code) {
        super(message);
        this.status = status;
        this.code = code;
    }

    protected BaseException(String message, Throwable cause, HttpStatus status, String code) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }
}
