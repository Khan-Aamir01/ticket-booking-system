package com.ticketbooking.theatre.service;

import com.ticketbooking.theatre.entity.Theatre;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

/**
 * Security authorization validator for Theatre and Screen operations.
 * Enforces: ADMIN has universal access, THEATRE_MANAGER only has access for their assigned venues.
 */
@Slf4j
@Service
public class TheatreAuthorizationService {

    public void verifyCanManageTheatre(Theatre theatre, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("Full authentication is required to perform this action");
        }

        boolean isAdmin = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(auth -> auth.equals("ROLE_ADMIN"));

        if (isAdmin) {
            return; // Universal admin access
        }

        boolean isManager = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(auth -> auth.equals("ROLE_THEATRE_MANAGER"));

        if (isManager) {
            String currentUserEmail = authentication.getName();
            if (theatre.getManager() != null && theatre.getManager().getEmail().equalsIgnoreCase(currentUserEmail)) {
                return; // Authorized assigned manager
            }
            log.warn("Manager '{}' attempted unauthorized action on theatre '{}' (id: {})",
                    currentUserEmail, theatre.getName(), theatre.getId());
            throw new AccessDeniedException("Access Denied: You are not the assigned manager for theatre '" + theatre.getName() + "'");
        }

        throw new AccessDeniedException("Access Denied: Insufficient permissions to manage theatres or screens");
    }
}
