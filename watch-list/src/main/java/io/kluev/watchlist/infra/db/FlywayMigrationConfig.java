package io.kluev.watchlist.infra.db;

import org.flywaydb.core.Flyway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * SETUP-003: project-wide versioned database migrations (Flyway).
 * <p/>
 * Applies {@code db/migration/V*.sql} on every application startup:
 * empty database -> baselines and runs all migrations; database at an older
 * schema version -> baselines at the recorded version and applies the
 * remaining ones.
 * <p>
 * The Flyway bean and the eager runner are wired explicitly so migration
 * execution never depends on Boot's Flyway auto-configuration conditions
 * being satisfied in every profile or context. This wiring is shared by all
 * modules: the schema (legacy tables plus any future module migrations)
 * lives under {@code src/main/resources/db/migration}.
 */
@Configuration
public class FlywayMigrationConfig {

    @Bean
    public Flyway flyway(DataSource dataSource) {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .validateOnMigrate(true)
                .load();
    }

    /**
     * Runs {@code flyway.migrate()} eagerly at bean construction. The runner
     * is instantiated after the Flyway bean (constructor injection), so
     * migrations are applied during context refresh, before the application
     * or tests use the DataSource.
     */
    @Bean
    public FlywayMigrationRunner flywayMigrationRunner(Flyway flyway) {
        return new FlywayMigrationRunner(flyway);
    }

    /** Eager Flyway migration runner instantiated with the Flyway bean. */
    public static class FlywayMigrationRunner {

        FlywayMigrationRunner(Flyway flyway) {
            flyway.migrate();
        }
    }
}
