package com.ticketbooking.seat.service;

import com.ticketbooking.common.exception.DuplicateResourceException;
import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.seat.dto.BulkSeatLayoutRequest;
import com.ticketbooking.seat.dto.RowLayoutRequest;
import com.ticketbooking.seat.dto.SeatLayoutResponse;
import com.ticketbooking.seat.entity.Seat;
import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.seat.mapper.SeatMapper;
import com.ticketbooking.seat.repository.SeatRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.service.TheatreAuthorizationService;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.entity.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SeatServiceUnitTest {

    @Mock
    private SeatRepository seatRepository;

    @Mock
    private ScreenRepository screenRepository;

    @Spy
    private SeatMapper seatMapper = new SeatMapper();

    @Spy
    private TheatreAuthorizationService authorizationService = new TheatreAuthorizationService();

    private SeatService seatService;

    private Screen testScreen;
    private Theatre testTheatre;
    private Authentication adminAuth;

    @BeforeEach
    void setUp() {
        seatService = new SeatService(seatRepository, screenRepository, seatMapper, authorizationService);

        testTheatre = Theatre.builder().name("PVR IMAX").city("Bengaluru").address("Whitefield").build();
        ReflectionTestUtils.setField(testTheatre, "id", 1L);

        testScreen = Screen.builder().theatre(testTheatre).name("Audi 1").totalSeats(600).isActive(true).build();
        ReflectionTestUtils.setField(testScreen, "id", 10L);

        adminAuth = new UsernamePasswordAuthenticationToken(
                "admin@system.com",
                "password",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
    }

    @Test
    @DisplayName("Should create bulk seat layout successfully in uniform grid mode")
    void shouldCreateUniformSeatLayout() {
        BulkSeatLayoutRequest request = new BulkSeatLayoutRequest(
                List.of("A", "B", "C"),
                10,
                SeatType.REGULAR,
                null
        );

        when(screenRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(testScreen));
        when(seatRepository.findByScreenIdAndSeatNumberIn(eq(10L), anyList())).thenReturn(Collections.emptyList());
        when(seatRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

        SeatLayoutResponse response = seatService.createBulkSeatLayout(10L, request, adminAuth);

        assertThat(response).isNotNull();
        assertThat(response.screenId()).isEqualTo(10L);
        assertThat(response.generatedSeatCount()).isEqualTo(30); // 3 rows * 10 seats
        assertThat(response.seats()).hasSize(30);
        assertThat(response.seats().get(0).seatNumber()).isEqualTo("A1");
        assertThat(response.seats().get(0).seatRow()).isEqualTo("A");
        assertThat(response.seats().get(0).seatType()).isEqualTo(SeatType.REGULAR);
        assertThat(response.seats().get(29).seatNumber()).isEqualTo("C10");

        // Verify correct seat-to-screen relationship
        ArgumentCaptor<List<Seat>> captor = ArgumentCaptor.forClass(List.class);
        verify(seatRepository).saveAll(captor.capture());
        for (Seat s : captor.getValue()) {
            assertThat(s.getScreen()).isEqualTo(testScreen);
        }
    }

    @Test
    @DisplayName("Should create tiered seat layout with Regular, Premium, and Recliner categories")
    void shouldCreateTieredSeatLayout() {
        BulkSeatLayoutRequest request = new BulkSeatLayoutRequest(
                null,
                null,
                null,
                List.of(
                        new RowLayoutRequest("A", 8, SeatType.RECLINER),
                        new RowLayoutRequest("B", 12, SeatType.PREMIUM),
                        new RowLayoutRequest("C", 15, SeatType.REGULAR)
                )
        );

        when(screenRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(testScreen));
        when(seatRepository.findByScreenIdAndSeatNumberIn(eq(10L), anyList())).thenReturn(Collections.emptyList());
        when(seatRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

        SeatLayoutResponse response = seatService.createBulkSeatLayout(10L, request, adminAuth);

        assertThat(response).isNotNull();
        assertThat(response.generatedSeatCount()).isEqualTo(35); // 8 + 12 + 15
        assertThat(response.seats().get(0).seatNumber()).isEqualTo("A1");
        assertThat(response.seats().get(0).seatType()).isEqualTo(SeatType.RECLINER);
        assertThat(response.seats().get(8).seatNumber()).isEqualTo("B1");
        assertThat(response.seats().get(8).seatType()).isEqualTo(SeatType.PREMIUM);
        assertThat(response.seats().get(20).seatNumber()).isEqualTo("C1");
        assertThat(response.seats().get(20).seatType()).isEqualTo(SeatType.REGULAR);
    }

    @Test
    @DisplayName("Should reject duplicate seat numbers within layout request")
    void shouldRejectDuplicateSeatNumbersInRequest() {
        // Row 'A' specified twice, creating duplicate seat numbers A1..A10
        BulkSeatLayoutRequest request = new BulkSeatLayoutRequest(
                null,
                null,
                null,
                List.of(
                        new RowLayoutRequest("A", 10, SeatType.REGULAR),
                        new RowLayoutRequest("A", 10, SeatType.PREMIUM)
                )
        );

        when(screenRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(testScreen));

        assertThatThrownBy(() -> seatService.createBulkSeatLayout(10L, request, adminAuth))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("Duplicate seat number 'A1'");

        verify(seatRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("Should reject duplicate seat numbers when they already exist in database for the screen")
    void shouldRejectWhenSeatsAlreadyExistInDatabase() {
        BulkSeatLayoutRequest request = new BulkSeatLayoutRequest(
                List.of("A"),
                5,
                SeatType.REGULAR,
                null
        );

        Seat existingSeat = Seat.builder().screen(testScreen).seatRow("A").seatNumber("A1").seatType(SeatType.REGULAR).build();

        when(screenRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(testScreen));
        when(seatRepository.findByScreenIdAndSeatNumberIn(eq(10L), anyList())).thenReturn(List.of(existingSeat));

        assertThatThrownBy(() -> seatService.createBulkSeatLayout(10L, request, adminAuth))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("Seats already exist in screen")
                .hasMessageContaining("A1");

        verify(seatRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("Should reject invalid layout: seatsPerRow <= 0")
    void shouldRejectInvalidSeatsPerRow() {
        BulkSeatLayoutRequest request = new BulkSeatLayoutRequest(
                List.of("A", "B"),
                0, // Invalid!
                SeatType.REGULAR,
                null
        );

        when(screenRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(testScreen));

        assertThatThrownBy(() -> seatService.createBulkSeatLayout(10L, request, adminAuth))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Seats per row must be at least 1");
    }

    @Test
    @DisplayName("Should reject invalid layout: blank row identifier")
    void shouldRejectBlankRowIdentifier() {
        BulkSeatLayoutRequest request = new BulkSeatLayoutRequest(
                List.of("A", "   "),
                10,
                SeatType.REGULAR,
                null
        );

        when(screenRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(testScreen));

        assertThatThrownBy(() -> seatService.createBulkSeatLayout(10L, request, adminAuth))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Row label cannot be null or blank");
    }

    @Test
    @DisplayName("Should reject when generated seats exceed configured screen capacity")
    void shouldRejectWhenSeatsExceedScreenCapacity() {
        // Screen totalSeats is 600, requesting 30 rows of 25 = 750 seats!
        List<String> thirtyRows = new ArrayList<>();
        for (char c = 'A'; c <= 'Z'; c++) thirtyRows.add(String.valueOf(c));
        thirtyRows.add("AA"); thirtyRows.add("BB"); thirtyRows.add("CC"); thirtyRows.add("DD");

        BulkSeatLayoutRequest request = new BulkSeatLayoutRequest(
                thirtyRows,
                25,
                SeatType.REGULAR,
                null
        );

        when(screenRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(testScreen));

        assertThatThrownBy(() -> seatService.createBulkSeatLayout(10L, request, adminAuth))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceeds configured screen capacity (600)");
    }

    @Test
    @DisplayName("Should retrieve large layout (500 seats) with correct relationships and ordering")
    void shouldRetrieveLargeLayout() {
        List<Seat> largeSeatList = new ArrayList<>(500);
        long idCounter = 1;
        for (int r = 0; r < 20; r++) {
            String row = String.valueOf((char) ('A' + r));
            for (int s = 1; s <= 25; s++) {
                Seat seat = Seat.builder()
                        .screen(testScreen)
                        .seatRow(row)
                        .seatNumber(row + s)
                        .seatType(r < 3 ? SeatType.RECLINER : (r < 8 ? SeatType.PREMIUM : SeatType.REGULAR))
                        .build();
                ReflectionTestUtils.setField(seat, "id", idCounter++);
                largeSeatList.add(seat);
            }
        }

        when(screenRepository.findByIdAndIsActiveTrue(10L)).thenReturn(Optional.of(testScreen));
        when(seatRepository.findByScreenIdOrderBySeatRowAscSeatNumberAsc(10L)).thenReturn(largeSeatList);

        SeatLayoutResponse response = seatService.getSeatLayoutByScreenId(10L);

        assertThat(response).isNotNull();
        assertThat(response.screenId()).isEqualTo(10L);
        assertThat(response.theatreName()).isEqualTo("PVR IMAX");
        assertThat(response.generatedSeatCount()).isEqualTo(500);
        assertThat(response.seats()).hasSize(500);
        assertThat(response.seats().get(0).seatNumber()).isEqualTo("A1");
        assertThat(response.seats().get(499).seatNumber()).isEqualTo("T25");
    }

    @Test
    @DisplayName("Should reject unassigned THEATRE_MANAGER on seat layout creation")
    void shouldRejectUnassignedManagerOnSeatCreation() {
        User otherManager = User.builder().email("other.mgr@cinema.com").role(UserRole.THEATRE_MANAGER).build();
        Theatre otherTheatre = Theatre.builder().name("Cinepolis").city("Delhi").manager(otherManager).build();
        Screen screenInOtherTheatre = Screen.builder().theatre(otherTheatre).name("Screen 1").totalSeats(100).build();
        ReflectionTestUtils.setField(screenInOtherTheatre, "id", 99L);

        when(screenRepository.findByIdAndIsActiveTrue(99L)).thenReturn(Optional.of(screenInOtherTheatre));

        BulkSeatLayoutRequest request = new BulkSeatLayoutRequest(List.of("A"), 10, SeatType.REGULAR, null);
        Authentication unauthorizedManagerAuth = new UsernamePasswordAuthenticationToken(
                "unauthorized@cinema.com",
                "password",
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_THEATRE_MANAGER"))
        );

        assertThatThrownBy(() -> seatService.createBulkSeatLayout(99L, request, unauthorizedManagerAuth))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("You are not the assigned manager");
    }
}
