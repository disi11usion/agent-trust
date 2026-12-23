package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test",
            "agenttrust.verify-only=true"
        })
class VerificationOnlyTest {
    @Test
    void writesRequireSignerBeforeAnyDatabaseAccess(
            @Autowired ExternalMandates mandates,
            @Autowired PaymentConfirmation payments,
            @Autowired MeterRegistry metrics,
            @Autowired JdbcClient jdbc) {
        // Include a real checkout so a disabled or misnamed meter cannot produce a false pass.
        assertThat(jdbc.sql("SELECT current_database()").query(String.class).single())
                .isEqualTo("agent_trust_test");
        var acquisitions = metrics.get("hikaricp.connections.acquire").timer();
        long before = acquisitions.count();
        assertThat(before).isPositive();
        var id = UUID.randomUUID();
        var forbidden = assertThatExceptionOfType(ResponseStatusException.class);
        forbidden
                .isThrownBy(() -> mandates.confirm(id, "owner", 1, "STANDARD"))
                .extracting(ResponseStatusException::getStatusCode)
                .isEqualTo(HttpStatus.FORBIDDEN);
        forbidden
                .isThrownBy(() -> mandates.approve(id, "owner", 2, id, "hash"))
                .extracting(ResponseStatusException::getStatusCode)
                .isEqualTo(HttpStatus.FORBIDDEN);
        forbidden
                .isThrownBy(() -> mandates.revoke(id, "owner", 1))
                .extracting(ResponseStatusException::getStatusCode)
                .isEqualTo(HttpStatus.FORBIDDEN);
        forbidden
                .isThrownBy(() -> payments.issue(id, "owner"))
                .extracting(ResponseStatusException::getStatusCode)
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(acquisitions.count()).isEqualTo(before);
    }
}
