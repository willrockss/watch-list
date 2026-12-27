package io.kluev.flow.infra.persistence;

import io.kluev.flow.testsupport.FlowEnginePostgresTestBase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DB-015 + SETUP-003/SETUP-004: verify the versioned migrations apply
 * cleanly, are idempotent, upgrade a database at the previous schema
 * version (Flyway baselines V1, applies V2), and create exactly the
 * contracted identity columns, constraints and indexes with 16 seeded
 * buckets.
 * <p>
 * Container wiring is declared on this concrete class: Spring only reliably
 * discovers {@code @Container}/{@code @DynamicPropertySource} on the test
 * class itself.
 * <p>
 * Every method first drops the flow engine tables (CASCADE) and re-applies
 * the versioned migration content through plain JDBC, so container reuse
 * across Gradle runs cannot leak stale schema state into the assertions.
 */
@SpringBootTest(properties = "spring.temporal.start-workers=false")
@Testcontainers
@Tag("IntegrationTest")
class FlowEngineMigrationTest extends FlowEnginePostgresTestBase {

    private static final String PREV_DB = "flow_engine_previous_version";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired
    private JdbcClient jdbcClient;

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @BeforeEach
    void ensureFlowEngineSchemaApplied() {
        jdbcClient.sql("DROP TABLE IF EXISTS flow_step_execution CASCADE").update();
        jdbcClient.sql("DROP TABLE IF EXISTS flow_attr CASCADE").update();
        jdbcClient.sql("DROP TABLE IF EXISTS flow_instance CASCADE").update();
        jdbcClient.sql("DROP TABLE IF EXISTS bucket_lock CASCADE").update();
        applyScript("/db/migration/V1__legacy_schema.sql");
        applyScript("/db/migration/V2__create_flow_engine.sql");
        assertThat(jdbcClient.sql("SELECT to_regclass('public.bucket_lock')").query(String.class).optional().orElse(null))
                .isNotNull();
    }

    @Test
    void clean_database_migration_creates_legacy_and_flow_engine_schema() {
        assertTableExists("telegram_session");
        assertTableExists("event_publication");
        assertTableExists("bucket_lock");
        assertTableExists("flow_instance");
        assertTableExists("flow_attr");
        assertTableExists("flow_step_execution");
    }

    @Test
    void seed_is_exactly_sixteen_buckets_with_ids_zero_to_fifteen() {
        assertThat(bucketCount()).isEqualTo(16);

        List<Integer> ids = jdbcClient.sql("SELECT bucket_id FROM bucket_lock ORDER BY bucket_id")
                .query((rs, _) -> rs.getInt(1))
                .list();
        assertThat(ids).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15);

        Integer min = jdbcClient.sql("SELECT min(bucket_id) FROM bucket_lock").query(Integer.class).single();
        Integer max = jdbcClient.sql("SELECT max(bucket_id) FROM bucket_lock").query(Integer.class).single();
        assertThat(min).isZero();
        assertThat(max).isEqualTo(15);
    }

    @Test
    void identity_columns_are_bigint_generated_always() {
        Integer flowId = jdbcClient.sql(
                        "INSERT INTO flow_instance (flow_type, current_step, business_key, virtual_bucket_id, status) "
                                + "VALUES ('MARK_AS_WATCHED', 'MARK_WATCHED', 'id-test', 0, 'READY') RETURNING id")
                .query(Integer.class)
                .single();
        assertThat(flowId).isPositive();

        assertThatThrownBy(() -> jdbcClient.sql(
                        "INSERT INTO flow_instance (id, flow_type, current_step, business_key, virtual_bucket_id, status) "
                                + "VALUES (99999, 'MARK_AS_WATCHED', 'MARK_WATCHED', 'id-test-2', 0, 'READY')")
                .update())
                .isInstanceOf(DataAccessException.class);

        jdbcClient.sql("INSERT INTO flow_step_execution (flow_id, step, attempt, status) VALUES (?, 'MARK_WATCHED', 1, 'SUCCEEDED')")
                .param(flowId)
                .update();
        assertThat(jdbcClient.sql("SELECT count(*) FROM flow_step_execution WHERE flow_id = ?").param(flowId).query(Integer.class).single())
                .isEqualTo(1);

        assertThatThrownBy(() -> jdbcClient.sql(
                        "INSERT INTO flow_step_execution (id, flow_id, step, attempt, status) VALUES (88888, ?, 'MARK_WATCHED', 1, 'SUCCEEDED')")
                .param(flowId)
                .update())
                .isInstanceOf(DataAccessException.class);

        assertThat(jdbcClient.sql("SELECT count(*) FROM pg_attribute WHERE attrelid='public.flow_instance'::regclass AND attname='id' AND attidentity='a'")
                .query(Integer.class).single())
                .isEqualTo(1);
        assertThat(jdbcClient.sql("SELECT count(*) FROM pg_attribute WHERE attrelid='public.flow_step_execution'::regclass AND attname='id' AND attidentity='a'")
                .query(Integer.class).single())
                .isEqualTo(1);
    }

    @Test
    void foreign_key_and_check_constraints_are_created() {
        assertThat(foreignKeyCount("flow_instance", "fk_flow_instance_bucket")).isEqualTo(1);
        assertThat(foreignKeyCount("flow_attr", "fk_flow_attr_flow_instance")).isEqualTo(1);
        assertThat(foreignKeyCount("flow_step_execution", "fk_flow_step_execution_flow_instance")).isEqualTo(1);

        assertThat(checkConstraintCount("chk_bucket_lock_owner")).isEqualTo(1);
        assertThat(checkConstraintCount("chk_bucket_lock_fencing_token")).isEqualTo(1);
        assertThat(checkConstraintCount("chk_flow_instance_status")).isEqualTo(1);
        assertThat(checkConstraintCount("chk_flow_instance_version")).isEqualTo(1);
        assertThat(checkConstraintCount("chk_flow_instance_step_attempt_count")).isEqualTo(1);
        assertThat(checkConstraintCount("chk_flow_attr_value")).isEqualTo(1);
        assertThat(checkConstraintCount("chk_flow_step_execution_attempt")).isEqualTo(1);
        assertThat(checkConstraintCount("chk_flow_step_execution_status")).isEqualTo(1);
    }

    @Test
    void contracted_indexes_exist_and_speculative_indexes_were_not_created() {
        assertThat(indexCount("idx_flow_step_execution_flow_started")).isEqualTo(1);
        assertThat(indexCount("idx_flow_instance_ready")).isEqualTo(1);

        assertThat(indexCount("idx_flow_instance_ready_execution")).isZero();
        assertThat(indexCount("idx_flow_instance_type")).isZero();
        assertThat(indexCountOnTable("flow_attr")).isEqualTo(1);
    }

    @Test
    void constraint_violations_are_rejected_by_postgresql() {
        // bucket_lock: duplicate bucket id violates the primary key
        // (bucket 0 is seeded by the migration).
        assertThatThrownBy(() -> jdbcClient.sql("INSERT INTO bucket_lock (bucket_id) VALUES (0)").update())
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcClient.sql(
                        "INSERT INTO flow_instance (flow_type, current_step, business_key, virtual_bucket_id, status) "
                                + "VALUES ('MARK_AS_WATCHED', 'MARK_WATCHED', 'bk-1', 0, 'BOGUS')")
                .update())
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcClient.sql(
                        "INSERT INTO flow_instance (flow_type, current_step, business_key, virtual_bucket_id, status) "
                                + "VALUES ('MARK_AS_WATCHED', 'MARK_WATCHED', 'bk-2', 99, 'READY')")
                .update())
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcClient.sql("INSERT INTO flow_attr (flow_id, code) VALUES (1, 'USER_ID')").update())
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcClient.sql(
                        "INSERT INTO flow_attr (flow_id, code, str_value, integer_value) VALUES (1, 'USER_ID', 'x', 1)")
                .update())
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcClient.sql(
                        "INSERT INTO flow_step_execution (flow_id, step, attempt, status) VALUES (1, 'MARK_WATCHED', 0, 'RUNNING')")
                .update())
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcClient.sql(
                        "INSERT INTO flow_step_execution (flow_id, step, attempt, status) VALUES (1, 'MARK_WATCHED', 1, 'BOGUS')")
                .update())
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void valid_minimal_flow_instance_and_attribute_round_trip() {
        Integer flowId = jdbcClient.sql(
                        "INSERT INTO flow_instance (flow_type, current_step, business_key, virtual_bucket_id, status) "
                                + "VALUES ('MARK_AS_WATCHED', 'MARK_WATCHED', 'bk-1', 0, 'READY') RETURNING id")
                .query(Integer.class)
                .single();
        assertThat(flowId).isPositive();

        jdbcClient.sql("INSERT INTO flow_attr (flow_id, code, str_value) VALUES (?, 'USER_ID', 'user-1')")
                .param(flowId)
                .update();

        assertThat(jdbcClient.sql("SELECT code FROM flow_attr WHERE flow_id = ? AND code = 'USER_ID'")
                .param(flowId)
                .query(String.class)
                .single())
                .isEqualTo("USER_ID");
    }

    @Test
    void migration_scripts_are_idempotent_when_applied_multiple_times() {
        applyScript("/db/migration/V1__legacy_schema.sql");
        applyScript("/db/migration/V1__legacy_schema.sql");
        applyScript("/db/migration/V2__create_flow_engine.sql");
        applyScript("/db/migration/V2__create_flow_engine.sql");

        assertThat(bucketCount()).isEqualTo(16);
        assertTableExists("bucket_lock");
        assertTableExists("flow_instance");
        assertTableExists("flow_attr");
        assertTableExists("flow_step_execution");
        assertThat(indexCount("idx_flow_instance_ready")).isEqualTo(1);
        assertThat(indexCount("idx_flow_step_execution_flow_started")).isEqualTo(1);
        assertThat(checkConstraintCount("chk_flow_attr_value")).isEqualTo(1);
        assertThat(foreignKeyCount("flow_instance", "fk_flow_instance_bucket")).isEqualTo(1);
    }

    @Test
    void migration_from_previous_schema_version_applies_flow_engine_tables() throws SQLException {
        try (Connection admin = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement stmt = admin.createStatement()) {
            stmt.executeUpdate("DROP DATABASE IF EXISTS " + PREV_DB);
            stmt.executeUpdate("CREATE DATABASE " + PREV_DB);
        }

        DataSource previousVersionDataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl().replace("/test", "/" + PREV_DB), postgres.getUsername(), postgres.getPassword());
        JdbcClient previousVersionClient = JdbcClient.create(previousVersionDataSource);

        applyScriptOn(previousVersionClient, "/db/migration/V1__legacy_schema.sql");
        assertThat(previousVersionClient.sql("SELECT to_regclass('public.download_content_process')")
                        .query(String.class).optional().orElse(null))
                .isNotNull();
        assertThat(previousVersionClient.sql("SELECT to_regclass('public.flow_instance')")
                        .query(String.class).optional().orElse(null))
                .isNull();

        Flyway flyway = Flyway.configure()
                .dataSource(previousVersionDataSource)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .validateOnMigrate(true)
                .load();
        flyway.migrate();

        assertThat(previousVersionClient.sql("SELECT to_regclass('public.flow_instance')").query(String.class).optional().orElse(null))
                .isNotNull();
        assertThat(previousVersionClient.sql("SELECT to_regclass('public.flow_step_execution')").query(String.class).optional().orElse(null))
                .isNotNull();
        assertThat(previousVersionClient.sql("SELECT count(*) FROM bucket_lock").query(Integer.class).single())
                .isEqualTo(16);
        assertThat(previousVersionClient.sql("SELECT count(*) FROM flyway_schema_history WHERE version = '2' AND success = true")
                .query(Integer.class).single())
                .isEqualTo(1);
    }

    private void applyScript(String resource) {
        applyScriptOn(jdbcClient, resource);
    }

    private void applyScriptOn(JdbcClient client, String resource) {
        for (String statement : splitStatements(readResource(resource))) {
            client.sql(statement).update();
        }
    }

    private static String[] splitStatements(String script) {
        String noComments = Arrays.stream(script.split("\n"))
                .map(l -> {
                    int comment = l.indexOf("--");
                    return comment >= 0 ? l.substring(0, comment) : l;
                })
                .collect(java.util.stream.Collectors.joining("\n"));
        return Arrays.stream(noComments.split(";"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
    }

    private int bucketCount() {
        return jdbcClient.sql("SELECT count(*) FROM bucket_lock").query(Integer.class).single();
    }

    private void assertTableExists(String tableName) {
        String result = jdbcClient.sql("SELECT to_regclass('public." + tableName + "')")
                .query(String.class)
                .optional()
                .orElse(null);
        assertThat(result).isNotNull();
    }

    private int foreignKeyCount(String table, String constraintName) {
        return jdbcClient.sql(
                        "SELECT count(*) FROM pg_constraint WHERE conrelid='public." + table + "'::regclass "
                                + "AND conname='" + constraintName + "' AND contype='f'")
                .query(Integer.class)
                .single();
    }

    private int checkConstraintCount(String constraintName) {
        return jdbcClient.sql("SELECT count(*) FROM pg_constraint WHERE conname='" + constraintName + "' AND contype='c'")
                .query(Integer.class)
                .single();
    }

    private int indexCount(String indexName) {
        return jdbcClient.sql("SELECT count(*) FROM pg_indexes WHERE schemaname='public' AND indexname='" + indexName + "'")
                .query(Integer.class)
                .single();
    }

    private int indexCountOnTable(String tableName) {
        return jdbcClient.sql("SELECT count(*) FROM pg_indexes WHERE schemaname='public' AND tablename='" + tableName + "'")
                .query(Integer.class)
                .single();
    }
}
