package com.agenttrust.web;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DemoGuardTest {
    private final DemoGuard guard = new DemoGuard("https://localhost:8443");

    @Test
    void requiresAnExactHttpsOrigin() {
        for (String invalid :
                new String[] {"http://localhost", "https://example.com/api", "https://user@example.com", "*"}) {
            assertThatThrownBy(() -> new DemoGuard(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void boundsCreationAcrossSessionsAndResetsAtMidnightUtc() {
        for (int minute = 0; minute < 6; minute++) {
            for (int i = 0; i < 5; i++)
                assertThat(guard.retryAfter("client", true, minute * 60)).isZero();
            assertThat(guard.retryAfter("client", true, minute * 60)).isPositive();
        }
        assertThat(guard.retryAfter("client", true, 360)).isEqualTo(86040);
        assertThat(guard.retryAfter("other", true, 360)).isZero();
        assertThat(guard.retryAfter("client", false, 360)).isZero();
        assertThat(guard.retryAfter("client", true, 86400)).isZero();
    }

    @Test
    void throttlesReadsAndWritesTogether() {
        for (int i = 0; i < 60; i++)
            assertThat(guard.retryAfter("client", false, 10)).isZero();
        assertThat(guard.retryAfter("client", true, 10)).isEqualTo(50);
        assertThat(guard.retryAfter("client", false, 60)).isZero();
    }
}
