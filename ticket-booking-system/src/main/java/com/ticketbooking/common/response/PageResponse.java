package com.ticketbooking.common.response;

import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Standard paginated response envelope for all paginated query endpoints.
 * Provides consistent metadata across the entire API without exposing internal Spring Data PageImpl properties.
 *
 * @param <T> Element type
 */
public record PageResponse<T>(
        List<T> content,
        int pageNumber,
        int pageSize,
        long totalElements,
        int totalPages,
        boolean isFirst,
        boolean isLast,
        boolean hasNext,
        boolean hasPrevious
) {
    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast(),
                page.hasNext(),
                page.hasPrevious()
        );
    }
}
