# Watch List

A playground for:
- **Workflow Engines & Durable Task Executors** (Temporal, Restate, naive FSM with DB state)
- **Spec Driven Development** ([spec-driven.md](https://github.com/github/spec-kit/blob/main/spec-driven.md))

## Universal Flow Engine (specs/003-flow-engine)

Versioned database migrations are managed by Flyway (`src/main/resources/db/migration`).
The previous `schema.sql` is deprecated and no longer executed (`spring.sql.init.mode: never`).
PostgreSQL connection settings are external (env vars `DB_HOST`/`DB_PORT`/`DB_NAME`/`DB_USERNAME`/`DB_PASSWORD`;
local defaults are placeholders only).

Every code change must compile successfully before it is considered complete, and each change is
accompanied by tests (unit tests via `unitTest`; `@Tag("IntegrationTest")` Spring Boot tests with
Testcontainers PostgreSQL via `integrationTest`).

Test commands:

```bash
./gradlew unitTest                       # unit tests (excludes @Tag("IntegrationTest"))
./gradlew integrationTest                 # Spring Boot / Testcontainers PostgreSQL tests
./gradlew test --tests "io.kluev.flow.**"  # flow engine (unit tests only)
./gradlew integrationTest --tests "io.kluev.flow.**"  # flow engine (Testcontainers Postgres, `@Tag("IntegrationTest")`)
./gradlew build                           # full build incl. compile of production + test code
```

Flow engine package layers (DEV-006): `io.kluev.flow.{domain,application,persistence,worker,config,support,testsupport}`; root `io.kluev.flow` holds the engine classes. JDBC/Spring must not leak past the `persistence`/`worker` boundaries into `domain`.
JDBC/Spring types must not leak into `flow.domain`.