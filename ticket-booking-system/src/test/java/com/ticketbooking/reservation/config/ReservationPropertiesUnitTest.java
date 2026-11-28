package com.ticketbooking.reservation.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class ReservationPropertiesUnitTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @EnableConfigurationProperties(ReservationProperties.class)
    static class TestConfig {
    }

    @Test
    @DisplayName("Should load default hold duration of 5 minutes when not configured")
    void shouldHaveDefaultHoldDurationOfFiveMinutes() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(ReservationProperties.class);
            ReservationProperties props = context.getBean(ReservationProperties.class);
            assertThat(props.getHoldDuration()).isEqualTo(Duration.ofMinutes(5));
        });
    }

    @Test
    @DisplayName("Should bind custom hold duration from reservation.hold-duration property")
    void shouldBindCustomHoldDuration() {
        contextRunner
                .withPropertyValues("reservation.hold-duration=10m")
                .run(context -> {
                    assertThat(context).hasSingleBean(ReservationProperties.class);
                    ReservationProperties props = context.getBean(ReservationProperties.class);
                    assertThat(props.getHoldDuration()).isEqualTo(Duration.ofMinutes(10));
                });
    }
}
