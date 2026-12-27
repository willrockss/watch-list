package io.kluev.flow.testsupport;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/**
 * SETUP-004: shared test utilities for flow engine integration tests.
 * <p>
 * Container wiring is intentionally NOT part of this class: Spring's
 * {@code @DynamicPropertySource}/{@code @ServiceConnection} and Testcontainers
 * {@code @Container} discovery are only guaranteed for fields/methods declared
 * on the concrete test class, so each concrete test class wires its own
 * static {@code PostgreSQLContainer} (see {@code FlowEngineMigrationTest}).
 */
public abstract class FlowEnginePostgresTestBase {

    /**
     * Read a classpath resource (e.g. {@code /sql/reset_flow_engine.sql} or
     * {@code /db/migration/V2__create_flow_engine.sql}) as a UTF-8 string.
     */
    protected static String readResource(String path) {
        try (InputStream in = FlowEnginePostgresTestBase.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Resource not found: " + path);
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                return reader.lines().collect(Collectors.joining("\n"));
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read resource: " + path, e);
        }
    }
}
