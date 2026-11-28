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
import com.ticketbooking.theatre.entity.ScreenType;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.theatre.mapper.ScreenMapper;
import com.ticketbooking.theatre.mapper.TheatreMapper;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.repository.TheatreRepository;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import com.ticketbooking.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TheatreServiceUnitTest {

    @Mock
    private TheatreRepository theatreRepository;

    @Mock
    private ScreenRepository screenRepository;

    @Mock
    private ShowRepository showRepository;

    @Mock
    private UserRepository userRepository;

    @Spy
    private TheatreMapper theatreMapper = new TheatreMapper();

    @Spy
    private ScreenMapper screenMapper = new ScreenMapper();

    @Spy
    private TheatreAuthorizationService authorizationService = new TheatreAuthorizationService();

    private TheatreService theatreService;

    @BeforeEach
    void setUp() {
        theatreService = new TheatreService(
                theatreRepository,
                screenRepository,
                showRepository,
                userRepository,
                theatreMapper,
                screenMapper,
                authorizationService
        );
    }

    private Authentication createAuth(String email, String role) {
        return new UsernamePasswordAuthenticationToken(
                email,
                "password",
                Collections.singletonList(new SimpleGrantedAuthority(role))
        );
    }

    @Test
    @DisplayName("Should create theatre successfully")
    void shouldCreateTheatreSuccessfully() {
        CreateTheatreRequest request = new CreateTheatreRequest(
                "PVR Superplex",
                "Mall Road",
                "Bangalore",
                "Karnataka",
                "560001",
                "+918012345678",
                null,
                null
        );

        when(theatreRepository.existsByNameIgnoreCaseAndCityIgnoreCase("PVR Superplex", "Bangalore")).thenReturn(false);
        when(theatreRepository.save(any(Theatre.class))).thenAnswer(invocation -> {
            Theatre t = invocation.getArgument(0);
            ReflectionTestUtils.setField(t, "id", 1L);
            return t;
        });

        TheatreResponse response = theatreService.createTheatre(request);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(1L);
        assertThat(response.name()).isEqualTo("PVR Superplex");
        assertThat(response.city()).isEqualTo("Bangalore");
    }

    @Test
    @DisplayName("Should throw DuplicateResourceException on duplicate theatre name and city")
    void shouldThrowDuplicateResourceExceptionWhenTheatreExists() {
        CreateTheatreRequest request = new CreateTheatreRequest(
                "PVR Superplex",
                "Mall Road",
                "Bangalore",
                null,
                null,
                null,
                null,
                null
        );

        when(theatreRepository.existsByNameIgnoreCaseAndCityIgnoreCase("PVR Superplex", "Bangalore")).thenReturn(true);

        assertThatThrownBy(() -> theatreService.createTheatre(request))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("PVR Superplex");
    }

    @Test
    @DisplayName("ADMIN should create screen successfully")
    void shouldAllowAdminToCreateScreen() {
        Theatre theatre = Theatre.builder().name("INOX").city("Mumbai").address("Nariman Point").build();
        ReflectionTestUtils.setField(theatre, "id", 10L);

        when(theatreRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(theatre));
        when(screenRepository.existsByTheatreIdAndNameIgnoreCase(10L, "Screen 1")).thenReturn(false);
        when(screenRepository.save(any(Screen.class))).thenAnswer(invocation -> {
            Screen s = invocation.getArgument(0);
            ReflectionTestUtils.setField(s, "id", 101L);
            return s;
        });

        CreateScreenRequest req = new CreateScreenRequest("Screen 1", 200, ScreenType.IMAX);
        Authentication adminAuth = createAuth("admin@system.com", "ROLE_ADMIN");

        ScreenResponse response = theatreService.createScreen(10L, req, adminAuth);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(101L);
        assertThat(response.name()).isEqualTo("Screen 1");
        assertThat(response.screenType()).isEqualTo(ScreenType.IMAX);
        assertThat(response.totalSeats()).isEqualTo(200);
    }

    @Test
    @DisplayName("Assigned THEATRE_MANAGER should create screen successfully")
    void shouldAllowAssignedManagerToCreateScreen() {
        User manager = User.builder().email("manager@inox.com").fullName("Inox Manager").role(UserRole.THEATRE_MANAGER).build();
        ReflectionTestUtils.setField(manager, "id", 2L);

        Theatre theatre = Theatre.builder().name("INOX").city("Mumbai").address("Nariman Point").manager(manager).build();
        ReflectionTestUtils.setField(theatre, "id", 10L);

        when(theatreRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(theatre));
        when(screenRepository.existsByTheatreIdAndNameIgnoreCase(10L, "Screen 2")).thenReturn(false);
        when(screenRepository.save(any(Screen.class))).thenAnswer(invocation -> {
            Screen s = invocation.getArgument(0);
            ReflectionTestUtils.setField(s, "id", 102L);
            return s;
        });

        CreateScreenRequest req = new CreateScreenRequest("Screen 2", 150, ScreenType.DOLBY);
        Authentication managerAuth = createAuth("manager@inox.com", "ROLE_THEATRE_MANAGER");

        ScreenResponse response = theatreService.createScreen(10L, req, managerAuth);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(102L);
        assertThat(response.name()).isEqualTo("Screen 2");
    }

    @Test
    @DisplayName("Unassigned THEATRE_MANAGER must be rejected with AccessDeniedException")
    void shouldRejectUnassignedManager() {
        User assignedManager = User.builder().email("manager1@theatre.com").fullName("Manager One").role(UserRole.THEATRE_MANAGER).build();
        Theatre theatre = Theatre.builder().name("Cinepolis").city("Delhi").address("Saket").manager(assignedManager).build();
        ReflectionTestUtils.setField(theatre, "id", 20L);

        when(theatreRepository.findByIdAndIsActiveTrue(20L)).thenReturn(Optional.of(theatre));

        CreateScreenRequest req = new CreateScreenRequest("Audi 1", 100, ScreenType.STANDARD);
        Authentication unauthorizedManagerAuth = createAuth("other.manager@theatre.com", "ROLE_THEATRE_MANAGER");

        assertThatThrownBy(() -> theatreService.createScreen(20L, req, unauthorizedManagerAuth))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("You are not the assigned manager");

        verify(screenRepository, never()).save(any(Screen.class));
    }

    @Test
    @DisplayName("Block deleting screen when active/scheduled shows exist (InvalidStateException -> 409)")
    void shouldBlockDeletingScreenWithActiveShows() {
        Theatre theatre = Theatre.builder().name("PVR").city("Pune").address("Koregaon").build();
        ReflectionTestUtils.setField(theatre, "id", 30L);

        Screen screen = Screen.builder().name("Audi 3").theatre(theatre).totalSeats(120).isActive(true).build();
        ReflectionTestUtils.setField(screen, "id", 301L);

        when(screenRepository.findById(301L)).thenReturn(Optional.of(screen));
        when(showRepository.existsByScreenIdAndStatus(301L, ShowStatus.SCHEDULED)).thenReturn(true);

        Authentication adminAuth = createAuth("admin@system.com", "ROLE_ADMIN");

        assertThatThrownBy(() -> theatreService.deleteScreen(301L, adminAuth))
                .isInstanceOf(InvalidStateException.class)
                .hasMessageContaining("Cannot delete screen with active or scheduled shows");

        verify(screenRepository, never()).save(any(Screen.class));
    }

    @Test
    @DisplayName("Allow deleting screen when no active shows exist")
    void shouldDeleteScreenWhenNoActiveShows() {
        Theatre theatre = Theatre.builder().name("PVR").city("Pune").address("Koregaon").build();
        ReflectionTestUtils.setField(theatre, "id", 30L);

        Screen screen = Screen.builder().name("Audi 3").theatre(theatre).totalSeats(120).isActive(true).build();
        ReflectionTestUtils.setField(screen, "id", 301L);

        when(screenRepository.findById(301L)).thenReturn(Optional.of(screen));
        when(showRepository.existsByScreenIdAndStatus(301L, ShowStatus.SCHEDULED)).thenReturn(false);

        Authentication adminAuth = createAuth("admin@system.com", "ROLE_ADMIN");

        theatreService.deleteScreen(301L, adminAuth);

        verify(screenRepository).save(argThat(s -> !s.isActive()));
    }
}
