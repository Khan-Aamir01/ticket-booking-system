package com.ticketbooking.theatre.mapper;

import com.ticketbooking.theatre.dto.CreateScreenRequest;
import com.ticketbooking.theatre.dto.ScreenResponse;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.Theatre;
import org.springframework.stereotype.Component;

/**
 * Mapper converting Screen entities and DTOs.
 */
@Component
public class ScreenMapper {

    public Screen toEntity(CreateScreenRequest request, Theatre theatre) {
        if (request == null || theatre == null) {
            return null;
        }

        return Screen.builder()
                .theatre(theatre)
                .name(request.name().trim())
                .totalSeats(request.totalSeats())
                .screenType(request.getScreenTypeOrDefault())
                .isActive(true)
                .build();
    }

    public ScreenResponse toResponse(Screen screen) {
        if (screen == null) {
            return null;
        }

        return new ScreenResponse(
                screen.getId(),
                screen.getTheatre().getId(),
                screen.getTheatre().getName(),
                screen.getName(),
                screen.getTotalSeats(),
                screen.getScreenType(),
                screen.isActive(),
                screen.getCreatedAt(),
                screen.getUpdatedAt()
        );
    }
}
