package com.agenttrust;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Keep all real database tests on the same isolated database and ephemeral keys. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test",
            "agenttrust.evidence.port=0",
            "logging.level.com.agenttrust.shared.ApiExceptionHandler=OFF"
        })
@Import(BackendIntegrationTest.FailureEndpoint.class)
public @interface PostgresTest {}
