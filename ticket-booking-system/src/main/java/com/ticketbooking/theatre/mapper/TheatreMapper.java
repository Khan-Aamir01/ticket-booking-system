package com.ticketbooking.theatre.mapper;

import com.ticketbooking.theatre.dto.CreateTheatreRequest;
import com.ticketbooking.theatre.dto.TheatreResponse;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.user.entity.User;
import org.springframework.stereotype.Component;

/**
 * Mapper converting Theatre entities and DTOs.
 */
@Component
public class TheatreMapper {

    public Theatre toEntity(CreateTheatreRequest request, User manager) {
        if (request == null) {
            return null;
        }

        return Theatre.builder()
                .name(request.name().trim())
                .address(request.address().trim())
                .city(request.city().trim())
                .state(request.state() != null ? request.state().trim() : null)
                .pincode(request.pincode() != null ? request.pincode().trim() : null)
                .phone(request.phone() != null ? request.phone().trim() : null)
                .manager(manager)
                .isActive(true)
                .build();
    }

    public TheatreResponse toResponse(Theatre theatre) {
        if (theatre == null) {
            return null;
        }

        Long managerId = theatre.getManager() != null ? theatre.getManager().getId() : null;
        String managerEmail = theatre.getManager() != null ? theatre.getManager().getEmail() : null;

        return new TheatreResponse(
                theatre.getId(),
                theatre.getName(),
                theatre.getAddress(),
                theatre.getCity(),
                theatre.getState(),
                theatre.getPincode(),
                theatre.getPhone(),
                managerId,
                managerEmail,
                theatre.isActive(),
                theatre.getCreatedAt(),
                theatre.getUpdatedAt()
        );
    }
}
