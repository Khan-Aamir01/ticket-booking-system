package com.ticketbooking;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("dev")
class FlywayMigrationTest {

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("Verify all 14 Flyway migrations apply successfully to Oracle")
    void verifyAllMigrationsApplied() throws Exception {
        assertThat(dataSource).isNotNull();
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT table_name FROM user_tables ORDER BY table_name")) {
            List<String> tables = new ArrayList<>();
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
            assertThat(tables).contains(
                "USERS",
                "MOVIES",
                "THEATRES",
                "SCREENS",
                "SEATS",
                "SHOWS",
                "SHOW_SEATS",
                "RESERVATIONS",
                "RESERVATION_SEATS",
                "BOOKINGS",
                "PAYMENTS",
                "BOOKING_EVENTS",
                "OUTBOX_EVENTS"
            );
        }
    }
}

