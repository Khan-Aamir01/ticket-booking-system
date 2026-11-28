package com.ticketbooking.theatre.service;

import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.InvalidStateException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.show.entity.ShowStatus;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.theatre.dto.CreateScreenRequest;
import com.ticketbooking.theatre.dto.CreateTheatreRequest;
import com.ticketbooking.theatre.dto.ScreenResponse;
import com.ticketbooking.theatre.dto.TheatreResponse;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.theatre.mapper.ScreenMapper;
import com.ticketbooking.theatre.mapper.TheatreMapper;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.repository.TheatreRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Service managing physical cinema theatres and their auditoriums (screens).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TheatreService {

    private final TheatreRepository theatreRepository;
    private final ScreenRepository screenRepository;
    private final ShowRepository showRepository;
    private final UserRepository userRepository;
    private final TheatreMapper theatreMapper;
    private final ScreenMapper screenMapper;
    private final TheatreAuthorizationService authorizationService;

    @Transactional
    public TheatreResponse createTheatre(CreateTheatreRequest request) {
        String trimmedName = request.name().trim();
        String trimmedCity = request.city().trim();

        if (theatreRepository.existsByNameIgnoreCaseAndCityIgnoreCase(trimmedName, trimmedCity)) {
            throw new DuplicateResourceException("Theatre", "name and city", trimmedName + ", " + trimmedCity);
        }

        User manager = null;
        if (request.managerEmail() != null && !request.managerEmail().isBlank()) {
            manager = userRepository.findByEmail(request.managerEmail().trim())
                    .orElseThrow(() -> new ResourceNotFoundException("User", request.managerEmail()));
        } else if (request.managerId() != null) {
            manager = userRepository.findById(request.managerId())
                    .orElseThrow(() -> new ResourceNotFoundException("User", request.managerId()));
        }

        Theatre theatre = theatreMapper.toEntity(request, manager);
        Theatre savedTheatre = theatreRepository.save(theatre);
        log.info("Created theatre with id: {} - '{}' in {}", savedTheatre.getId(), savedTheatre.getName(), savedTheatre.getCity());

        return theatreMapper.toResponse(savedTheatre);
    }

    @Transactional(readOnly = true)
    public TheatreResponse getTheatreById(Long id) {
        Theatre theatre = theatreRepository.findByIdAndIsActiveTrue(id)
                .orElseThrow(() -> new ResourceNotFoundException("Theatre", id));
        return theatreMapper.toResponse(theatre);
    }

    @Transactional(readOnly = true)
    public List<TheatreResponse> getAllActiveTheatres() {
        return theatreRepository.findAllByIsActiveTrue().stream()
                .map(theatreMapper::toResponse)
                .toList();
    }

    @Transactional
    public ScreenResponse createScreen(Long theatreId, CreateScreenRequest request, Authentication authentication) {
        Theatre theatre = theatreRepository.findByIdAndIsActiveTrue(theatreId)
                .orElseThrow(() -> new ResourceNotFoundException("Theatre", theatreId));

        // Enforce RBAC: ADMIN or assigned THEATRE_MANAGER
        authorizationService.verifyCanManageTheatre(theatre, authentication);

        String trimmedScreenName = request.name().trim();
        if (screenRepository.existsByTheatreIdAndNameIgnoreCase(theatreId, trimmedScreenName)) {
            throw new DuplicateResourceException("Screen", "name within theatre", trimmedScreenName);
        }

        Screen screen = screenMapper.toEntity(request, theatre);
        Screen savedScreen = screenRepository.save(screen);
        log.info("Created screen with id: {} - '{}' in theatre '{}'", savedScreen.getId(), savedScreen.getName(), theatre.getName());

        return screenMapper.toResponse(savedScreen);
    }

    @Transactional(readOnly = true)
    public List<ScreenResponse> getScreensByTheatre(Long theatreId) {
        theatreRepository.findByIdAndIsActiveTrue(theatreId)
                .orElseThrow(() -> new ResourceNotFoundException("Theatre", theatreId));

        return screenRepository.findByTheatreIdAndIsActiveTrue(theatreId).stream()
                .map(screenMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ScreenResponse getScreenById(Long screenId) {
        Screen screen = screenRepository.findByIdAndIsActiveTrue(screenId)
                .orElseThrow(() -> new ResourceNotFoundException("Screen", screenId));
        return screenMapper.toResponse(screen);
    }

    @Transactional
    public void deleteScreen(Long screenId, Authentication authentication) {
        Screen screen = screenRepository.findById(screenId)
                .orElseThrow(() -> new ResourceNotFoundException("Screen", screenId));

        // Enforce RBAC: ADMIN or assigned THEATRE_MANAGER
        authorizationService.verifyCanManageTheatre(screen.getTheatre(), authentication);

        // Block deleting a screen that has active/scheduled shows
        boolean hasActiveShows = showRepository.existsByScreenIdAndStatus(screenId, ShowStatus.SCHEDULED);
        if (hasActiveShows) {
            log.warn("Blocked deletion of screen {} because it has active scheduled shows", screenId);
            throw new InvalidStateException("Cannot delete screen with active or scheduled shows. Please cancel or complete all active shows first.");
        }

        // Soft delete: keep screen in DB for audit and historical reporting
        screen.setActive(false);
        screenRepository.save(screen);
        log.info("Soft-deleted screen with id: {} - '{}'", screenId, screen.getName());
    }
}
