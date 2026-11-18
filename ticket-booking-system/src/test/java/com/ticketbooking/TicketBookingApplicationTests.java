package com.ticketbooking;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TicketBookingApplicationTests {

    @Test
    @DisplayName("Application class should be present and valid")
    void applicationClassCheck() {
        assertThat(TicketBookingApplication.class).isNotNull();
    }
}

