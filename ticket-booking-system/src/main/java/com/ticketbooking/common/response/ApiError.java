package com.ticketbooking.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;

/**
 * Standardized API error representation serialized as the JSON body for all client error responses.
 *
 * @param timestamp    UTC timestamp when the error occurred.
 * @param status       HTTP response status code (e.g. 400, 404, 409, 500).
 * @param code         Machine-readable domain error code (e.g. SEAT_UNAVAILABLE, RESOURCE_NOT_FOUND).
 * @param message      Human-readable explanation of the error.
 * @param path         Request URI that triggered the failure.
 * @param fieldErrors  Map of field name to validation failure message (omitted when null or empty).
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(
        Instant timestamp,
        int status,
        String code,
        String message,
        String path,
        Map<String, String> fieldErrors
) {

    public static ApiError of(int status, String code, String message, String path) {
        return new ApiError(Instant.now(), status, code, message, path, null);
    }

    public static ApiError of(int status, String code, String message, String path, Map<String, String> fieldErrors) {
        return new ApiError(Instant.now(), status, code, message, path, fieldErrors);
    }
}
