package com.ticketbooking;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.oracle.OracleContainer;

import java.util.List;

/**
 * Shared abstract base test class for all Spring Boot integration tests.
 * 
 * Provides:
 * 1. Singleton Oracle 23c Free container lifecycle across the entire test suite.
 * 2. Dynamic property registration for DataSource and Flyway.
 * 3. Automatic table cleanup between tests in reverse foreign key order.
 */
@SpringBootTest
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    protected static final OracleContainer ORACLE_CONTAINER;

    static {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        ORACLE_CONTAINER = new OracleContainer("gvenzl/oracle-free:23-slim-faststart")
                .withReuse(true);
        ORACLE_CONTAINER.start();
    }

    @DynamicPropertySource
    static void configureOracleProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", ORACLE_CONTAINER::getJdbcUrl);
        registry.add("spring.datasource.username", ORACLE_CONTAINER::getUsername);
        registry.add("spring.datasource.password", ORACLE_CONTAINER::getPassword);
        registry.add("spring.datasource.driver-class-name", ORACLE_CONTAINER::getDriverClassName);
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "ALTER SESSION SET TIME_ZONE = 'UTC'");
        registry.add("spring.flyway.validate-on-migrate", () -> "false");

        // Run Flyway repair on container start to clear any transient failed schema history record
        try {
            org.flywaydb.core.Flyway.configure()
                    .dataSource(ORACLE_CONTAINER.getJdbcUrl(), ORACLE_CONTAINER.getUsername(), ORACLE_CONTAINER.getPassword())
                    .load()
                    .repair();
        } catch (Exception ignored) {
        }
    }

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    /**
     * Reverse foreign-key dependency order for clean deletion between test methods.
     * Prevents cross-test data pollution in the shared container.
     */
    private static final List<String> CLEANUP_TABLES = List.of(
            "processed_events",
            "outbox_events",
            "booking_events",
            "payment_events",
            "payment_refunds",
            "payments",
            "bookings",
            "reservation_seats",
            "reservations",
            "show_seats",
            "shows",
            "seats",
            "screens",
            "theatres",
            "movies",
            "refresh_tokens",
            "users"
    );

    @AfterEach
    void cleanDatabase() {
        for (String table : CLEANUP_TABLES) {
            try {
                jdbcTemplate.execute("DELETE FROM " + table);
            } catch (Exception ignored) {
                // Table does not exist yet or empty
            }
        }
    }
}
