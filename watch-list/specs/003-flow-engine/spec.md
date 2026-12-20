# Universal Flow Engine — Technical Specification

**Document status:** Draft  
**Document version:** 1.2  
**Target platform:** Java / Spring, PostgreSQL  
**Purpose:** A universal engine for durable, sequential execution of business processes (Flows).

---

## 1. Purpose and Scope

Universal Flow Engine executes multiple business-process instances using shared infrastructure. It provides:

- durable storage of each Flow Instance state in PostgreSQL;
- storage of arbitrary Flow attributes separately from the main instance record;
- Java-based implementation of business logic and steps;
- distribution of execution among Workers using virtual buckets;
- recovery after a Worker or application restart;
- retry of failed step executions according to a Flow-level RetryPolicy;
- execution history for diagnostics, analysis, and future UI presentation;
- archival of terminal Flow Instances together with their attributes and execution history.

The first release supports sequential steps. Conditional transitions may be implemented in the Java code of a particular Flow. Flow definitions are not stored in the database; there is no separate DSL.

### 1.1. Out of Scope for the First Release

- database tables representing `FlowDefinition` or `FlowStep`;
- a separate lock for each Flow Instance;
- a complex queueing subsystem;
- dependencies between different Flows;
- a generic compensation/saga mechanism;
- a DSL for defining process sequences;
- multi-tenancy.

Step execution history is stored in `flow_step_execution` and is part of the first release.

---

## 2. Core Concepts

### 2.1. Flow

A `Flow` is a Java class that contains the business logic of a process and defines the behavior of its steps.

Examples:

- `MarkAsWatchedFlow`;
- `SearchMovieFlow`.

A Flow is normally a Spring singleton and **must be stateless** with respect to individual Flow Instances. State belonging to a particular instance must not be stored in fields of the singleton.

A Flow is identified by its `type`. There is deliberately no Flow version field or version-based lookup. If a new implementation is required, a new Flow is added with a new `type` (for example, `SEARCH_MOVIE_V2`). Existing instances continue to use their original `flow_type` and therefore their original registered implementation. No in-place version migration is provided by the engine.

### 2.2. Flow Instance

A `flow_instance` row represents one concrete execution of a Flow. It contains:

- a sequence-generated `BIGINT` identifier;
- the Flow type;
- the current Step;
- a business key;
- a status;
- a virtual bucket identifier;
- the next eligible execution time;
- technical fields for optimistic locking and retry diagnostics.

One Java Flow class may serve many `flow_instance` rows.

### 2.3. Flow Attributes

`flow_attr` stores arbitrary attributes belonging to a Flow Instance.

Four value types are supported and represented by dedicated domain Value Objects:

- `StringAttr`, stored in `str_value TEXT`;
- `IntegerAttr`, stored in `integer_value INTEGER` and represented in Java as `Integer`;
- `DecimalAttr`, stored in `decimal_value NUMERIC` and represented in Java as `BigDecimal`;
- `JsonAttr`, stored in `json_value JSONB` and represented in Java as Jackson 3 `tools.jackson.databind.JsonNode`.

The attribute value is never represented as an untyped primitive or `Object` inside the domain model. The persistence mapper converts between these Value Objects and the corresponding PostgreSQL columns.

`JsonNode` is the abstract base type of the Jackson JSON Tree Model. `ObjectNode` and `ArrayNode` are used to construct JSON objects and arrays. <Cite ref="turn563533search11"/>

Each attribute is identified by `(flow_id, code)`.

### 2.4. Virtual Bucket

A virtual bucket is a unit of workload distribution and concurrency control. Multiple Flow Instances associated with the same business entity may have the same `virtual_bucket_id`. At any given time, no more than one current Worker owns a bucket.

### 2.5. Worker

A Worker requests a batch of eligible Flow Instances; the claim operation selects those instances and acquires the associated Virtual Bucket leases in the same transaction. The Worker then invokes `FlowRunner` for the returned instances.

### 2.6. Step

A Step is a logical unit of work inside a particular Flow implementation. In the first release, Steps are implemented as methods in the Java Flow class; the name of the current Step is stored in `flow_instance.current_step`.

One `FlowRunner` invocation executes a sequence of Steps, continuing while each Step returns `StepResult.Action.NEXT`. The invocation stops when the Flow completes, fails, requests a delayed execution, requests a retry, or execution ownership is lost. Each Step has its own short start/persistence transactions; no database transaction is held across the entire Flow.

---

## 3. Architecture

```text
                         +----------------------+
                         |        Worker        |
                         +----------+-----------+
                                    |
                                    | claim work (one DB transaction)
                                    v
                 +------------------------------------------+
                 |       WorkClaimRepository                |
                 |                                          |
                 |  1. Select eligible flow_instance rows   |
                 |  2. Lock their bucket_lock rows           |
                 |     (FOR UPDATE SKIP LOCKED)              |
                 |  3. Acquire/renew bucket leases and       |
                 |     fencing tokens                       |
                 |  4. Return the selected Flow Instances    |
                 +---------------------+--------------------+
                                       |
                                       | ClaimedBatch
                                       v
                         +----------------------+
                         |      FlowRunner      |
                         | execute Steps       |
                         +----------+-----------+
                                    |
                    +---------------+----------------+
                    |                                |
                    v                                v
          +------------------+             +------------------+
          |   FlowRegistry   |             |  FlowRepository  |
          | FlowType -> Flow |             | load / save      |
          +--------+---------+             +--------+---------+
                   |                                |
                   v                                v
          +------------------+             +------------------+
          | Concrete Flow    |             |    PostgreSQL    |
          | business logic   |             | flow_instance    |
          | step transitions |             | flow_attr        |
          +------------------+             | bucket_lock      |
                                           | flow_step_execution|
                                           +------------------+
```

The initial work-claim operation is deliberately combined: selecting eligible `flow_instance` rows and acquiring the corresponding Virtual Bucket leases happen in the same short database transaction. The Worker does not first claim an arbitrary bucket and only later load its Flow Instances. The transaction locks the relevant `bucket_lock` rows while selecting eligible instances, updates the leases/fencing tokens, and returns the selected instances as one claimed batch.

### 3.1. Component Responsibilities

| Component | Responsibility |
|---|---|
| `Flow` | Business logic, selection of the next Step, and classification of expected errors as retryable or terminal |
| `FlowContext` | State and attributes of one Flow Instance |
| `FlowRegistry` | Resolves a Flow implementation by `FlowType` |
| `FlowRunner` | Executes Steps sequentially within one invocation and manages each Step attempt/result |
| `FlowRepository` | Loads state and atomically persists results |
| `Worker` | Requests a batch of eligible Flow Instances with their bucket leases, then invokes FlowRunner sequentially |
| `WorkClaimRepository` | In one transaction selects eligible Flow Instances, locks their bucket rows, acquires leases, and returns a claimed batch |
| `bucket_lock` | Bucket lease and fencing-token management |

The key principle is: **a Flow is a finite-state machine implemented in Java, while its current state and context are persisted in PostgreSQL.**

---

## 4. PostgreSQL Data Model

Core tables:

1. `flow_instance` — current state of Flow Instances.
2. `flow_attr` — attributes of Flow Instances.
3. `bucket_lock` — ownership leases for virtual buckets.
4. `flow_step_execution` — execution history for each Step attempt.

Archive tables are described in Section 15 and must be part of the intended architecture.

### 4.1. `flow_instance`

All persisted entity identifiers use PostgreSQL sequence-backed `BIGINT` identity columns (`GENERATED ALWAYS AS IDENTITY`). This applies to `flow_instance.id` and `flow_step_execution.id`; foreign keys use the same `BIGINT` type. Attribute rows use the composite key `(flow_id, code)`. `locked_by` is a Worker process identifier, not a database entity ID, and is stored as `VARCHAR(100)`.

```sql
CREATE TABLE flow_instance (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    flow_type           VARCHAR(100) NOT NULL,
    current_step        VARCHAR(100) NOT NULL,

    business_key        VARCHAR(200) NOT NULL,
    virtual_bucket_id   INTEGER NOT NULL,

    status              VARCHAR(20) NOT NULL,

    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    next_execution_at   TIMESTAMPTZ,

    version             BIGINT NOT NULL DEFAULT 0,

    step_attempt_count  INTEGER NOT NULL DEFAULT 0,
    last_failed_step    VARCHAR(100),
    last_error          TEXT,
    last_error_at       TIMESTAMPTZ,

    CONSTRAINT chk_flow_instance_status
        CHECK (status IN (
            'READY', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED'
        )),

    CONSTRAINT chk_flow_instance_version
        CHECK (version >= 0),

    CONSTRAINT chk_flow_instance_step_attempt_count
        CHECK (step_attempt_count >= 0)
);
```

The `bucket_lock` table is shown below. In a migration, create `bucket_lock` before adding the foreign key from `flow_instance`, or add that foreign key in a separate `ALTER TABLE` after both tables exist.

| Column | Purpose |
|---|---|
| `id` | Sequence-generated Flow Instance identifier (`BIGINT`) |
| `flow_type` | Flow implementation identifier, e.g. `SEARCH_MOVIE` |
| `current_step` | Name of the current Step |
| `business_key` | Identifier of the business entity |
| `virtual_bucket_id` | Bucket assigned to this instance |
| `status` | Current lifecycle status |
| `created_at` | Creation timestamp |
| `updated_at` | Last update timestamp |
| `next_execution_at` | Earliest time at which the instance may execute again |
| `version` | Optimistic-lock counter for this database row; **not a Flow implementation version** |
| `step_attempt_count` | Number of attempts for the current Step; reset when the Flow moves to another Step |
| `last_failed_step` | Step on which the most recent error occurred |
| `last_error` | Description of the most recent error |
| `last_error_at` | Timestamp of the most recent error |

`business_key` separates the process type from the business entity being processed. For example, different Flows for the same order may share a `business_key` and therefore be assigned to the same bucket.

Multi-tenancy is not supported in the first release; there is no `tenant_id`. `business_key` is used as the business-entity key for bucket assignment.

### 4.2. Flow Instance Statuses

| Status | Meaning |
|---|---|
| `READY` | Not currently executing; eligible when `next_execution_at` is `NULL` or has been reached |
| `RUNNING` | A Step is currently being executed |
| `COMPLETED` | Successfully completed |
| `FAILED` | Terminated due to an error or exhausted retries |
| `CANCELLED` | Cancelled |

`RUNNING` is a process state, not proof that a Worker is still alive or still owns the bucket. Actual ownership is determined by `bucket_lock`.

The Worker selects only `READY` instances whose `next_execution_at` is `NULL` or `<= now()`. A future `next_execution_at` does not introduce another lifecycle status: it simply makes a `READY` instance temporarily ineligible for selection. External-event wake-up is out of scope.

### 4.3. `flow_attr`

```sql
CREATE TABLE flow_attr (
    flow_id       BIGINT NOT NULL
                  REFERENCES flow_instance(id)
                  ON DELETE CASCADE,

    code          VARCHAR(100) NOT NULL,

    str_value      TEXT,
    integer_value  INTEGER,
    decimal_value  NUMERIC,
    json_value     JSONB,

    PRIMARY KEY (flow_id, code),

    CONSTRAINT chk_flow_attr_value
        CHECK (num_nonnulls(str_value, integer_value, decimal_value, json_value) = 1)
);
```

Rules:

- A Flow Instance cannot have two attributes with the same `code`.
- Each attribute contains exactly one value: a string, an integer, a decimal number, or JSON.
- `num_nonnulls(...) = 1` prevents both missing values and multiple populated value columns.
- `str_value` is mapped to `StringAttr`.
- `integer_value INTEGER` is mapped to `IntegerAttr` (`Integer` in Java).
- `decimal_value NUMERIC` is mapped to `DecimalAttr` (`BigDecimal` in Java).
- `json_value JSONB` is mapped to `JsonAttr` (`tools.jackson.databind.JsonNode` in Java).

JSONB accepts any valid JSON value: object, array, string, number, boolean, or JSON `null`. SQL `NULL` means that no value is present and is rejected by the constraint. A separate `value_type` column is unnecessary because the populated value column determines the type.

#### Attribute Indexes

If querying Flow Instances by attribute values becomes necessary:

```sql
CREATE INDEX idx_flow_attr_str
    ON flow_attr (code, str_value, flow_id)
    WHERE str_value IS NOT NULL;

CREATE INDEX idx_flow_attr_integer
    ON flow_attr (code, integer_value, flow_id)
    WHERE integer_value IS NOT NULL;

CREATE INDEX idx_flow_attr_decimal
    ON flow_attr (code, decimal_value, flow_id)
    WHERE decimal_value IS NOT NULL;
```

If attributes are used only as Step execution context, these indexes may be omitted. The primary key `(flow_id, code)` is sufficient for that use case.

### 4.4. `bucket_lock`

```sql
CREATE TABLE bucket_lock (
    bucket_id       INTEGER PRIMARY KEY,
    locked_by       VARCHAR(100),
    locked_until    TIMESTAMPTZ,
    fencing_token   BIGINT NOT NULL DEFAULT 0,

    CONSTRAINT chk_bucket_lock_owner
        CHECK (
            (locked_by IS NULL AND locked_until IS NULL)
            OR (locked_by IS NOT NULL AND locked_until IS NOT NULL)
        ),

    CONSTRAINT chk_bucket_lock_fencing_token
        CHECK (fencing_token >= 0)
);
```

The table stores independent ownership state for each bucket:

- `bucket_id` — virtual bucket identifier;
- `locked_by` — stable Worker process identifier (not a database entity identifier);
- `locked_until` — lease expiration timestamp;
- `fencing_token` — monotonically increasing ownership-generation token.

The first release uses exactly 16 buckets. The value is defined in code as `BUCKET_COUNT = 16` and is not configurable.

```sql
INSERT INTO bucket_lock (bucket_id)
SELECT generate_series(0, 15);

ALTER TABLE flow_instance
    ADD CONSTRAINT fk_flow_instance_bucket
    FOREIGN KEY (virtual_bucket_id)
    REFERENCES bucket_lock(bucket_id);
```

The `fencing_token` is incremented whenever a bucket is claimed by a new owner. The database claim transaction returns this token with each selected Flow Instance so the Runner can validate ownership when persisting results.

`virtual_bucket_id` is calculated as:

```java
int bucketId = Math.floorMod(businessKey.hashCode(), BUCKET_COUNT);
```

Only `business_key` is used; `tenant_id` is not part of the calculation. The bucket count is fixed in code and must not change during operation of the first release.

### 4.5. `flow_instance` Indexes

Primary index for selecting ready work:

```sql
CREATE INDEX idx_flow_instance_ready
    ON flow_instance (virtual_bucket_id)
    WHERE status = 'READY';
```

If delayed execution requires filtering or sorting by time:

```sql
CREATE INDEX idx_flow_instance_ready_execution
    ON flow_instance (virtual_bucket_id, next_execution_at)
    WHERE status = 'READY';
```

For lookup by Flow type, if such a query is required:

```sql
CREATE INDEX idx_flow_instance_type
    ON flow_instance (flow_type, created_at DESC);
```

Do not create every possible index by default. Validate the final set against actual queries and query plans.

---

## 5. Virtual Bucket Claiming and Flow Selection

### 5.1. Worker Algorithm

1. The Worker starts a short work-claim database transaction.
2. In that transaction, it selects eligible `flow_instance` rows and locks their corresponding `bucket_lock` rows using `FOR UPDATE OF b SKIP LOCKED`.
3. For each distinct selected bucket, it acquires the lease by updating `locked_by`, `locked_until`, and `fencing_token`.
4. The same transaction returns the selected Flow Instances together with their bucket lease/fencing-token data, then commits.
5. The Worker executes the returned Flow Instances sequentially per bucket, outside the claiming transaction.
6. Before persisting a result, it verifies that it still owns the bucket.

Selecting eligible Flow Instances and acquiring the leases for their buckets are one logical and transactional claim operation. There is no separate preliminary phase that claims buckets without simultaneously selecting the work to be processed. Business logic must not keep the work-claim transaction open for its entire execution.

### 5.2. Work Selection Query

The work-claim query returns concrete eligible Flow Instances and locks the associated bucket rows in the same transaction; it does not return only bucket identifiers:

```sql
SELECT
    f.id,
    f.current_step,
    f.virtual_bucket_id,
    b.locked_by,
    b.locked_until,
    b.fencing_token
FROM flow_instance f
JOIN bucket_lock b ON b.bucket_id = f.virtual_bucket_id
WHERE f.status = 'READY'
  AND (f.next_execution_at IS NULL OR f.next_execution_at <= statement_timestamp())
  AND (b.locked_until IS NULL OR b.locked_until < statement_timestamp())
ORDER BY f.created_at ASC, f.id ASC
FOR UPDATE OF b SKIP LOCKED
LIMIT 100;
```

Important properties:

- `LIMIT 100` limits the number of Flow Instance rows, not the number of distinct buckets.
- The query may return multiple instances from the same bucket.
- A Worker may receive multiple instances from one bucket; those instances must execute sequentially.
- `SKIP LOCKED` allows another Worker to skip bucket rows already locked by a concurrent transaction.
- `bucket_id` is the primary key of `bucket_lock`.
- `created_at ASC, id ASC` provides deterministic ordering. The Worker must execute selected instances sequentially.

If the query returns multiple instances from one bucket, the lease and `fencing_token` are updated only once for that bucket. Within a bucket, instances are processed sequentially by `created_at ASC`, with sequence-generated `id ASC` as a stable tie-breaker.

### 5.3. Lease Renewal

Within the claiming transaction, after selecting the work, the Worker updates each distinct bucket:

```sql
UPDATE bucket_lock
SET
    locked_by = :worker_id,
    locked_until = clock_timestamp() + interval '60 seconds',
    fencing_token = fencing_token + 1
WHERE bucket_id = :bucket_id
RETURNING bucket_id, locked_by, locked_until, fencing_token;
```

The lease duration is fixed at 60 seconds. The Worker renews the lease every 30 seconds, updating `locked_until` only if both `locked_by` and `fencing_token` still match.

The Worker must retain the `fencing_token` received for each claimed bucket and pass it through execution and result persistence.

### 5.4. Lease Renewal and Release

A lease must expire after a bounded period so that a bucket can be reclaimed after an unexpected Worker termination.

The Worker sends a heartbeat every 30 seconds and extends the lease by another 60 seconds. If renewal fails or ownership is lost, the Worker must stop starting new Flow Instances in that bucket. Results of already-running Steps must not be persisted unless the owner, fencing token, and lease are successfully validated.

A bucket is released after the Worker has processed the entire batch it claimed. The Worker releases each bucket using a conditional update on `bucket_id`, `locked_by`, and `fencing_token`, setting `locked_by = NULL` and `locked_until = NULL`. This condition is mandatory so that an old Worker cannot release a lock that has already been acquired by a new owner.

### 5.5. Batch Processing Rule

Claiming a bucket does not mean that every selected Flow Instance has already been executed or must be moved to another state.

The Worker processes the selected batch sequentially. After the entire claimed batch has been processed, it releases the claimed buckets. If only part of the batch is processed because the Worker stops or fails, unprocessed Flow Instances remain `READY` and can be selected after the bucket is released or its lease expires.

---

## 6. Java API

### 6.1. Abstract Flow

```java
public abstract class Flow {

    public abstract FlowType type();

    public abstract RetryPolicy retryPolicy();

    public abstract StepResult execute(FlowContext context);
}
```

A Flow receives the context of one instance and selects the Step to execute based on `context.currentStep()`.

The Flow type is the sole implementation identifier. There is no `version()` method. A new implementation must be registered under a new Flow type.

### 6.2. Step Result

```java
import java.time.Instant;
import java.util.Objects;

public record StepResult(
    Action action,
    StepName nextStep,
    Instant nextExecutionAt,
    ErrorMessage error
) {
    public enum Action {
        NEXT,
        COMPLETE,
        WAIT,
        RETRY,
        FAIL
    }

    public StepResult {
        Objects.requireNonNull(action, "Action must not be null");

        switch (action) {
            case NEXT -> Objects.requireNonNull(nextStep, "NEXT requires nextStep");
            case WAIT -> Objects.requireNonNull(nextExecutionAt, "WAIT requires nextExecutionAt");
            case RETRY, FAIL -> Objects.requireNonNull(error, "RETRY and FAIL require an error");
            case COMPLETE -> { }
        }
    }

    public static StepResult next(StepName step) {
        return new StepResult(Action.NEXT, step, null, null);
    }

    public static StepResult complete() {
        return new StepResult(Action.COMPLETE, null, null, null);
    }

    public static StepResult waitUntil(Instant at) {
        return new StepResult(Action.WAIT, null, at, null);
    }

    public static StepResult retry(ErrorMessage error) {
        return new StepResult(Action.RETRY, null, null, error);
    }

    public static StepResult fail(ErrorMessage error) {
        return new StepResult(Action.FAIL, null, null, error);
    }
}
```

Semantics:

| `StepResult.Action` | Result |
|---|---|
| `NEXT` | Persist the selected next Step and continue executing it within the same Runner invocation. The Flow Instance remains `READY` between Step attempts and is immediately started again by the Runner. |
| `COMPLETE` | Complete the Flow Instance with status `COMPLETED` and stop the invocation. |
| `WAIT` | Keep the current Step and set the Flow Instance to `READY` with the supplied future `next_execution_at`; stop the invocation. |
| `RETRY` | Treat the returned error as retryable. The Runner applies the Flow's RetryPolicy to the current Step, schedules another attempt by setting `READY` and `next_execution_at`, or sets `FAILED` if attempts are exhausted; stop the invocation. |
| `FAIL` | Terminate the Flow Instance with status `FAILED` and stop the invocation. |

`NEXT` is an immediate transition within the current Runner invocation, not a request for a separate invocation. `WAIT` and `RETRY` both use the same `READY` lifecycle status and differ only in why/how `next_execution_at` is set. The Runner does not infer business decisions: the Flow explicitly returns the action. The Runner owns retry counting, backoff calculation, persistence, and scheduling.

The `StepResult` constructor must validate the fields required by each action. Fields not applicable to an action must be `null`.

### 6.3. Domain Value Objects and FlowContext

Domain entities and Flow APIs use Value Objects rather than raw primitives for domain concepts. The database and framework boundaries may use primitive/JDBC representations, but values are converted to validated Value Objects before entering the domain model.

At minimum, the domain model defines the following Value Objects:

```java
import java.util.Objects;
import java.util.Optional;

public record FlowType(String value) {
    public FlowType {
        Objects.requireNonNull(value, "Flow type must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Flow type must not be blank");
        }
        if (value.length() > 100) {
            throw new IllegalArgumentException("Flow type must not exceed 100 characters");
        }
    }
}

public record FlowId(long value) {
    public FlowId {
        if (value <= 0) throw new IllegalArgumentException("Flow id must be positive");
    }
}

public record StepName(String value) {
    public StepName {
        Objects.requireNonNull(value, "Step name must not be null");
        if (value.isBlank()) throw new IllegalArgumentException("Step name must not be blank");
    }
}

public record BusinessKey(String value) {
    public BusinessKey {
        Objects.requireNonNull(value, "Business key must not be null");
        if (value.isBlank()) throw new IllegalArgumentException("Business key must not be blank");
    }
}

public record AttributeCode(String value) {
    public AttributeCode {
        Objects.requireNonNull(value, "Attribute code must not be null");
        if (value.isBlank()) throw new IllegalArgumentException("Attribute code must not be blank");
    }
}

public record VirtualBucketId(int value) {
    public VirtualBucketId {
        if (value < 0 || value >= 16) throw new IllegalArgumentException("Bucket id must be in [0, 15]");
    }
}

public record StepAttemptCount(int value) {
    public StepAttemptCount {
        if (value < 0) throw new IllegalArgumentException("Attempt count must not be negative");
    }
}

public record OptimisticLockVersion(long value) {
    public OptimisticLockVersion {
        if (value < 0) throw new IllegalArgumentException("Version must not be negative");
    }
}

public record WorkerId(String value) {
    public WorkerId {
        Objects.requireNonNull(value, "Worker id must not be null");
        if (value.isBlank()) throw new IllegalArgumentException("Worker id must not be blank");
    }
}

public record FencingToken(long value) {
    public FencingToken {
        if (value < 0) throw new IllegalArgumentException("Fencing token must not be negative");
    }
}

public record ErrorMessage(String value) {
    public ErrorMessage {
        Objects.requireNonNull(value, "Error message must not be null");
        if (value.isBlank()) throw new IllegalArgumentException("Error message must not be blank");
    }
}

public enum FlowStatus {
    READY, RUNNING, COMPLETED, FAILED, CANCELLED
}
```

Attribute values are also represented by dedicated Value Objects. A sealed hierarchy prevents unsupported attribute types from entering the domain model:

```java
import java.math.BigDecimal;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

public sealed interface AttributeValue
    permits StringAttr, IntegerAttr, DecimalAttr, JsonAttr { }

public record StringAttr(String value) implements AttributeValue {
    public StringAttr { Objects.requireNonNull(value, "String attribute must not be null"); }
}

public record IntegerAttr(Integer value) implements AttributeValue {
    public IntegerAttr { Objects.requireNonNull(value, "Integer attribute must not be null"); }
}

public record DecimalAttr(BigDecimal value) implements AttributeValue {
    public DecimalAttr { Objects.requireNonNull(value, "Decimal attribute must not be null"); }
}

public record JsonAttr(JsonNode value) implements AttributeValue {
    public JsonAttr { Objects.requireNonNull(value, "JSON attribute must not be null"); }
}
```

The domain model uses dedicated types for status, bucket identity, attempt count, and optimistic-lock version. Enums such as `FlowStatus` and `StepResult.Action` are acceptable where the domain is a closed set; numeric and textual domain concepts use validated Value Objects.

`FlowContext` exposes typed attribute access and mutation. It must not expose `put(AttributeCode, Object)`:

```java
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

public class FlowContext {
    private final FlowInstance instance;
    private final Map<AttributeCode, AttributeValue> attributes;

    public FlowContext(
        FlowInstance instance,
        Map<AttributeCode, AttributeValue> attributes
    ) {
        this.instance = instance;
        this.attributes = new java.util.HashMap<>(attributes);
    }

    public FlowId flowId() { return instance.id(); }
    public FlowType flowType() { return instance.flowType(); }
    public StepName currentStep() { return instance.currentStep(); }
    public BusinessKey businessKey() { return instance.businessKey(); }
    public StepAttemptCount stepAttemptCount() { return instance.stepAttemptCount(); }
    public Optional<StepName> lastFailedStep() { return instance.lastFailedStep(); }
    public Optional<ErrorMessage> lastError() { return instance.lastError(); }
    public Optional<Instant> lastErrorAt() { return instance.lastErrorAt(); }

    public Optional<StringAttr> getStringAttr(AttributeCode code) {
        return Optional.ofNullable(attributes.get(code));
    }

    public Optional<IntegerAttr> getIntegerAttr(AttributeCode code) {
        return Optional.ofNullable(attributes.get(code));
    }

    public Optional<DecimalAttr> getDecimalAttr(AttributeCode code) {
        return Optional.ofNullable(attributes.get(code));
    }

    public Optional<JsonAttr> getJsonAttr(AttributeCode code) {
        return Optional.ofNullable(attributes.get(code));
    }

    public void put(AttributeCode code, StringAttr value) { attributes.put(code, value); }
    public void put(AttributeCode code, IntegerAttr value) { attributes.put(code, value); }
    public void put(AttributeCode code, DecimalAttr value) { attributes.put(code, value); }
    public void put(AttributeCode code, JsonAttr value) { attributes.put(code, value); }

    public Map<AttributeCode, AttributeValue> attributes() {
        return Map.copyOf(attributes);
    }
}
```

The persistence mapper converts the four Value Objects to/from `str_value`, `integer_value`, `decimal_value`, and `json_value`. Jackson 3 uses `tools.jackson.databind.JsonNode`, not the Jackson 2 package `com.fasterxml.jackson.databind.JsonNode`. <Cite ref="turn563533search11"/>

### 6.4. FlowInstance Java Model

```java
import java.time.Instant;
import java.util.Optional;

public record FlowInstance(
    FlowId id,
    FlowType flowType,
    StepName currentStep,
    BusinessKey businessKey,
    VirtualBucketId virtualBucketId,
    FlowStatus status,
    StepAttemptCount stepAttemptCount,
    Optional<StepName> lastFailedStep,
    Optional<ErrorMessage> lastError,
    Optional<Instant> lastErrorAt,
    OptimisticLockVersion version
) { }
```

The record intentionally uses Value Objects for domain concepts. Database mapping converts `BIGINT`, `VARCHAR`, and other SQL values into these types. The `version` Value Object is exclusively the optimistic-lock counter and is not a Flow implementation version.

### 6.5. FlowRegistry

Spring injects all registered Flow implementations into the registry. Each implementation is indexed by its unique `type`:

```java
@Component
public class FlowRegistry {

    private final Map<FlowType, Flow> flows;

    public FlowRegistry(List<Flow> flowList) {
        this.flows = flowList.stream()
            .collect(Collectors.toMap(
                Flow::type,
                Function.identity()
            ));
    }

    public Flow get(FlowType type) {
        Flow flow = flows.get(type);
        if (flow == null) {
            throw new IllegalStateException("Flow not registered: " + type.value());
        }
        return flow;
    }
}
```

Duplicate Flow types are an application configuration error and must prevent startup. A new implementation is introduced by adding a new Flow class with a new type; the registry does not support multiple versions under one type.

### 6.6. Work Claim and FlowRepository

The claim operation returns the Flow Instance data selected by the same transaction that acquired its Virtual Bucket lease. The Worker passes that claimed snapshot to the Runner; the Runner does not perform a second initial lookup by ID.

```java
public record ExecutionLease(
    VirtualBucketId bucketId,
    WorkerId workerId,
    FencingToken fencingToken,
    Instant expiresAt
) { }

public record ClaimedFlowInstance(
    FlowInstance instance,
    ExecutionLease lease
) { }

public record ClaimedBatch(List<ClaimedFlowInstance> instances) { }

public interface WorkClaimRepository {
    ClaimedBatch claimReadyInstances(WorkerId workerId, int limit);
}
```

```java
public interface FlowRepository {

    Map<AttributeCode, AttributeValue> loadAttributes(FlowId flowId);

    FlowInstance startStep(FlowInstance instance, ExecutionLease lease);

    void saveResult(
        FlowInstance instance,
        FlowContext context,
        StepResult result,
        ExecutionLease lease
    );
}
```

The actual `saveResult` implementation must atomically persist attribute changes and the Flow state transition.

The persistence contract must receive bucket-claim details: at minimum `bucket_id`, `worker_id`, and the issued `fencing_token`. These may be encapsulated in an `ExecutionLease` value object.

### 6.7. FlowRunner

```java
@Component
public class FlowRunner {

    private final FlowRepository repository;
    private final FlowRegistry registry;

    public FlowRunner(FlowRepository repository, FlowRegistry registry) {
        this.repository = repository;
        this.registry = registry;
    }

    public void run(ClaimedFlowInstance claimed) {
        FlowInstance instance = claimed.instance();
        ExecutionLease lease = claimed.lease();

        if (instance.status() != FlowStatus.READY) {
            return;
        }

        Flow flow = registry.get(instance.flowType());

        while (true) {
            // Validates lease/version, marks this Step RUNNING, increments
            // step_attempt_count, and creates its history row atomically.
            instance = repository.startStep(instance, lease);

            Map<AttributeCode, AttributeValue> attributes =
                repository.loadAttributes(instance.id());
            FlowContext context = new FlowContext(instance, attributes);

            final StepResult result;
            try {
                result = Objects.requireNonNull(
                    flow.execute(context), "Flow.execute must return a StepResult"
                );
            } catch (RuntimeException unexpected) {
                repository.saveUnexpectedFailure(instance, context, unexpected, lease);
                return;
            }

            // Persists this Step's attributes, state transition, and history row
            // atomically, and returns the fresh instance snapshot/version.
            instance = repository.saveResult(instance, context, result, lease);

            if (result.action() != StepResult.Action.NEXT) {
                return;
            }

            // Continue only from the freshly persisted READY state. The next
            // loop iteration starts the next Step and re-loads its attributes.
            if (instance.status() != FlowStatus.READY) {
                return;
            }
        }
    }
}
```

The code is illustrative; repository methods must implement the transactional guarantees described in Section 7. `startStep` and `saveResult` each use a short transaction. No transaction spans calls to business code or the complete Flow. `saveResult` returns the updated Flow Instance so the next Step uses the current `current_step` and optimistic-lock version, never the stale claim snapshot.

Expected business/integration errors must be caught and classified by the Flow, then returned as `StepResult.retry(...)` or `StepResult.fail(...)`. An unexpected `RuntimeException` escaping `flow.execute` is treated as a programming/technical failure: the Runner records it and moves the instance to `FAILED` without retry. JVM-fatal `Error` instances are not caught as ordinary execution failures. Persistence, optimistic-lock, and lease-validation failures are infrastructure failures; they must not be converted into a business retry or hidden by the Flow.

The Runner validates lease ownership when starting and persisting every Step. If ownership is lost, it must not start another Step or commit a stale result. The Worker heartbeat continues while the Runner is executing the sequence.

---

## 7. Execution and Result-Persistence Rules

### 7.1. Recovery of RUNNING Instances After Worker Loss

If a bucket lease expires while an instance remains in `RUNNING`, the new bucket owner must recover that instance before normal processing. The recovery procedure runs in one transaction and:

1. verifies that the previous lease has expired and that the new Worker owns the bucket with the current `fencing_token`;
2. finds the unfinished `flow_step_execution` row with status `RUNNING` for the instance;
3. changes that history row to `INTERRUPTED`, sets `completed_at` and `duration_ms`, and records an error message describing the Worker loss or lease expiration;
4. changes `flow_instance.status` back to `READY` without changing `current_step`, so the same Step is retried;
5. increments `flow_instance.version`.

After recovery, the Flow Instance is eligible for normal selection as a `READY` instance. The retry may repeat an external side effect, so idempotency requirements still apply. A Worker that has lost its lease must not perform recovery.

### 7.2. Delayed Execution Using READY

`READY` is the only non-running, non-terminal state for an executable Flow Instance. The `next_execution_at` column determines when a `READY` instance may be selected:

- `NULL` — eligible immediately;
- less than or equal to the current database time — eligible;
- later than the current database time — not yet eligible.

There is no `WAITING` value in `FlowStatus` and no scheduler transition between lifecycle statuses. The Worker work-claim query filters on `next_execution_at`, so delayed business execution (`StepResult.Action.WAIT`) and retry scheduling (`StepResult.Action.RETRY`) use the same `READY` status and scheduling mechanism. External-event waiting is out of scope for the first release.

### 7.3. Multi-Step Runner Invocation

1. The Worker calls the work-claim operation. In one transaction, it selects eligible `READY` Flow Instances (`next_execution_at IS NULL OR next_execution_at <= now()`) and acquires the leases for their buckets.
2. The claim operation returns a batch of `ClaimedFlowInstance` values, each containing the selected Flow Instance snapshot and its `ExecutionLease`.
3. The Worker calls `FlowRunner.run(claimedInstance)` sequentially for each selected instance.
4. The Runner verifies that the instance is `READY` and atomically starts the current Step: it validates the lease and optimistic-lock version, changes the instance to `RUNNING`, increments `step_attempt_count`, and creates a `flow_step_execution` row with status `RUNNING`.
5. The Runner resolves the implementation using `flow_type`, loads the latest attributes, creates a fresh `FlowContext`, and invokes `flow.execute(context)`.
6. The Flow returns a `StepResult`. Expected business/integration exceptions are classified by the Flow and represented as `RETRY` or `FAIL`; unexpected `RuntimeException` is handled by the Runner as a terminal technical failure.
7. The repository atomically persists the Step's attribute changes, the Flow Instance transition, retry-related fields, and the final Step history status. It validates optimistic locking and bucket ownership/fencing token.
8. If the action is `NEXT`, the Runner receives the updated Flow Instance and loops to start the next Step in the same invocation. It reloads attributes and creates a new `FlowContext` for that Step.
9. If the action is `COMPLETE`, `WAIT`, `RETRY`, or `FAIL`, the Runner stops. `WAIT` and `RETRY` persist `READY` with a future `next_execution_at`; `COMPLETE` and `FAIL` persist terminal statuses.
10. If the lease is lost or persistence validation fails, the Runner stops and must not execute or commit further work under the stale lease.

Each Step start and result is committed in its own short transaction. Business code runs outside database transactions. A Runner invocation therefore executes multiple Steps sequentially without holding one long transaction across the Flow.

### 7.4. Atomic Persistence

The following changes must be committed in one transaction:

- persist changes to `flow_attr`;
- update `flow_instance.current_step`;
- update `flow_instance.status`;
- update `updated_at` and retry-related fields;
- increment `flow_instance.version`;
- validate the expected optimistic-lock version;
- validate current bucket ownership and the fencing token;
- finalize the corresponding `flow_step_execution` history row.

If optimistic-lock or lease validation fails, the result must be rejected. Attribute changes must never be committed without the corresponding state transition.

### 7.5. Optimistic Locking

`flow_instance.version` protects one database row against stale updates. It is unrelated to Flow implementation versioning, which is not part of this design.

For example:

```sql
UPDATE flow_instance
SET
    current_step = :current_step,
    status = :status,
    version = version + 1,
    updated_at = now()
WHERE id = :flow_id
  AND version = :expected_version;
```

If zero rows are updated, the state was changed concurrently or the expected row version is stale. The persistence transaction must roll back without partially committing attributes or execution history.

### 7.6. Lease and Fencing-Token Validation

`bucket_lock.fencing_token` protects against a stale bucket owner, while `flow_instance.version` protects against a stale update of an individual Flow Instance. These are separate protection mechanisms.

Before persisting a result, verify that:

- `locked_by` matches the Worker that executed the Step;
- `fencing_token` matches the token received when the bucket was claimed;
- the lease is still valid at commit time.

Perform this validation inside the result-persistence transaction. A Worker that has lost ownership must not commit its result.

---

## 8. Retries and Idempotency

An external service may successfully perform an operation, after which the Worker may crash before the result is committed to the database. The Step may therefore execute again after recovery. External operations should be idempotent whenever possible.

Example idempotency key:

```java
String idempotencyKey = context.flowId().value() + ":" + context.currentStep().value();
```

### 8.1. Flow-Level RetryPolicy

The first release defines exactly one global RetryPolicy per Flow. All Steps in that Flow use the same policy. Per-Step RetryPolicy configuration and overrides are not supported in the first release. A Flow may still implement different business error-handling behavior in different Steps, but retry parameters are shared by the entire Flow.

```java
import java.time.Duration;

public record RetryPolicy(
    int maxAttempts,
    Duration initialDelay,
    double multiplier,
    Duration maxDelay
) {
}
```

```java
public abstract class Flow {
    public abstract FlowType type();
    public abstract RetryPolicy retryPolicy();
    public abstract StepResult execute(FlowContext context);
}
```

`maxAttempts` is the maximum number of executions of one Step, including retries. `initialDelay`, `multiplier`, and `maxDelay` define the backoff schedule. The numerical values have not yet been agreed and remain an open question.

RetryPolicy is an infrastructure-level mechanism, not a business decision mechanism. The Flow understands the meaning of expected business and integration errors and explicitly classifies them by returning either `StepResult.retry(error)` or `StepResult.fail(error)`. The Flow does not calculate delays or manage attempt counters. The Runner applies RetryPolicy only to the explicit `RETRY` action. If the retry limit is exhausted, the Runner records the exhaustion and moves the instance to `FAILED`.

An unexpected `RuntimeException` escaping `flow.execute` is not retried: the Runner records it as a technical/programming failure and moves the instance directly to `FAILED`. The Flow should catch only expected exceptions it knows how to classify. JVM-fatal `Error` instances are not treated as ordinary Step failures. Infrastructure failures in repository operations, optimistic locking, or lease validation are not converted into `RETRY` or `FAILED` business results; they abort the current invocation and are handled by recovery/operational error handling.

### 8.2. Error and Attempt State

`flow_instance` stores:

- `step_attempt_count` — number of executions of the current Step; incremented when each attempt starts and reset when the Flow moves to another Step;
- `last_failed_step` — name of the Step where the most recent error occurred;
- `last_error` — description of the most recent error;
- `last_error_at` — timestamp of the most recent error.

These fields are exposed through `FlowContext`, allowing the Flow to make business decisions based on error history. The full attempt history is stored in `flow_step_execution`.

For `StepResult.Action.RETRY`, the Runner checks the current Step's `step_attempt_count` against `maxAttempts`. If attempts remain, it calculates `next_execution_at` using the Flow's RetryPolicy, stores the instance as `READY`, finalizes the current history row with the retry outcome, and ends the current Runner invocation. If attempts are exhausted, it stores `FAILED` and records retry exhaustion. For `StepResult.Action.FAIL`, the Runner immediately stores `FAILED` without another attempt. For an unexpected `RuntimeException`, the Runner also stores `FAILED` without retry. `WAIT` stores `READY` with the explicit `next_execution_at` supplied by the Flow; it is a business delay, not a retry, and does not consume another attempt until the Step starts again. All outcomes and decisions are recorded in `flow_step_execution`.

The `maxAttempts` limit applies to executions of the current Step, including the initial execution. The counter is reset when the Flow advances to a different Step using `NEXT`. A retry does not advance `current_step`. The `initialDelay`, `multiplier`, and `maxDelay` parameters determine the delay between retry attempts. A total elapsed retry deadline is not defined in this release; only the attempt limit and maximum individual delay are defined.

### 8.3. Idempotency

If an external service does not support idempotency, consider local deduplication or a transactional outbox. The retry mechanism provides repeated execution but does not, by itself, guarantee exactly-once execution of external side effects.

---

## 9. Flow Evolution and Compatibility

There is no Flow implementation version column, Java `version()` method, or version-based registry lookup.

If a new implementation is needed, add a new Flow class and assign it a new unique `type`. For example, an existing `SEARCH_MOVIE` implementation may remain registered while a redesigned implementation is introduced as `SEARCH_MOVIE_V2`. New instances that require the new behavior are created with the new `flow_type`. Existing instances retain their original `flow_type` and continue to resolve to the original implementation.

The engine does not automatically migrate existing instances from one Flow type to another. If such migration is ever required, it must be a separate, explicitly designed business operation. The optimistic-lock column `flow_instance.version` is not related to this mechanism and must remain in place.

---

## 10. Example Flow Implementations

The example retry values below are illustrative only and have not been approved as production settings. The values of `maxAttempts`, `initialDelay`, `multiplier`, and `maxDelay` remain open.

### 10.1. `MarkAsWatchedFlow`

This Flow has two Steps:

1. `MARK_WATCHED`;
2. `SEND_NOTIFICATION`.

```java
@Component
public class MarkAsWatchedFlow extends Flow {

    private final MovieService movieService;
    private final NotificationService notificationService;

    public MarkAsWatchedFlow(
        MovieService movieService,
        NotificationService notificationService
    ) {
        this.movieService = movieService;
        this.notificationService = notificationService;
    }

    @Override
    public FlowType type() {
        return new FlowType("MARK_AS_WATCHED");
    }

    @Override
    public RetryPolicy retryPolicy() {
        return new RetryPolicy(5, Duration.ofSeconds(5), 2.0, Duration.ofMinutes(5));
    }

    @Override
    public StepResult execute(FlowContext context) {
        return switch (context.currentStep().value()) {
            case "MARK_WATCHED" -> markWatched(context);
            case "SEND_NOTIFICATION" -> sendNotification(context);
            default -> throw new IllegalStateException(
                "Unknown step: " + context.currentStep()
            );
        };
    }

    private StepResult markWatched(FlowContext context) {
        movieService.markAsWatched(
            context.getStringAttr(new AttributeCode("USER_ID")).orElseThrow().value(),
            context.getStringAttr(new AttributeCode("MOVIE_ID")).orElseThrow().value()
        );
        return StepResult.next(new StepName("SEND_NOTIFICATION"));
    }

    private StepResult sendNotification(FlowContext context) {
        notificationService.send(
            context.getStringAttr(new AttributeCode("USER_ID")).orElseThrow().value(),
            "The movie has been marked as watched"
        );
        return StepResult.complete();
    }
}
```

### 10.2. `SearchMovieFlow`

This Flow has two Steps:

1. `FIND_ON_KINOPOISK`;
2. `SEND_CHAT_MSG`.

```java
@Component
public class SearchMovieFlow extends Flow {

    private final KinopoiskService kinopoiskService;
    private final ChatService chatService;

    public SearchMovieFlow(
        KinopoiskService kinopoiskService,
        ChatService chatService
    ) {
        this.kinopoiskService = kinopoiskService;
        this.chatService = chatService;
    }

    @Override
    public FlowType type() {
        return new FlowType("SEARCH_MOVIE");
    }

    @Override
    public RetryPolicy retryPolicy() {
        return new RetryPolicy(5, Duration.ofSeconds(5), 2.0, Duration.ofMinutes(5));
    }

    @Override
    public StepResult execute(FlowContext context) {
        return switch (context.currentStep().value()) {
            case "FIND_ON_KINOPOISK" -> findOnKinopoisk(context);
            case "SEND_CHAT_MSG" -> sendChatMsg(context);
            default -> throw new IllegalStateException(
                "Unknown step: " + context.currentStep()
            );
        };
    }

    private StepResult findOnKinopoisk(FlowContext context) {
        MovieInfo movie = kinopoiskService.find(
            context.getStringAttr(new AttributeCode("MOVIE_TITLE")).orElseThrow().value()
        );

        if (movie == null) {
            return StepResult.fail(new ErrorMessage("Movie not found"));
        }

        context.put(new AttributeCode("FOUND_MOVIE_ID"), new StringAttr(movie.id()));
        context.put(new AttributeCode("FOUND_MOVIE_TITLE"), new StringAttr(movie.title()));
        context.put(new AttributeCode("FOUND_MOVIE_URL"), new StringAttr(movie.url()));
        return StepResult.next(new StepName("SEND_CHAT_MSG"));
    }

    private StepResult sendChatMsg(FlowContext context) {
        chatService.sendMessage(
            context.getStringAttr(new AttributeCode("CHAT_ID")).orElseThrow().value(),
            "Movie found: "
                + context.getStringAttr(new AttributeCode("FOUND_MOVIE_TITLE")).orElseThrow().value()
                + "\n"
                + context.getStringAttr(new AttributeCode("FOUND_MOVIE_URL")).orElseThrow().value()
        );
        return StepResult.complete();
    }
}
```

These examples illustrate the separation between infrastructure and business logic: a concrete Flow knows its Steps and services, but does not manage transactions, locks, or state persistence.

---

## 11. Step Execution History

`flow_step_execution` is part of the first release and stores one row for every Step execution, including retries. It supports execution analysis and future display of Flow history in a UI.

```sql
CREATE TABLE flow_step_execution (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    flow_id         BIGINT NOT NULL
                    REFERENCES flow_instance(id) ON DELETE CASCADE,

    step_name       VARCHAR(100) NOT NULL,
    attempt         INTEGER NOT NULL,
    status          VARCHAR(20) NOT NULL,

    started_at      TIMESTAMPTZ NOT NULL,
    completed_at    TIMESTAMPTZ,
    duration_ms     BIGINT,
    error_message   TEXT,

    CONSTRAINT chk_flow_step_execution_attempt CHECK (attempt > 0),
    CONSTRAINT chk_flow_step_execution_status
        CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'WAITING', 'INTERRUPTED'))
);

CREATE INDEX idx_flow_step_execution_flow_started
    ON flow_step_execution (flow_id, started_at, id);
```

Each Step execution creates a row with status `RUNNING`. After execution, the row is updated with its final status, `completed_at`, duration, and error if present. The history status `WAITING` records that this particular Step attempt requested a delay; it is not a `FlowStatus` and does not create a separate Flow lifecycle state. A retryable failed attempt is recorded as `FAILED` in history even though its Flow Instance remains `READY` for a later attempt. Creation of the start record and persistence of the result must account for unexpected Worker termination: a row left in `RUNNING` means that execution did not finish normally, but does not prove that an external side effect did not occur.

The history table does not replace the diagnostic fields in `flow_instance`. Those fields provide fast access to the latest state; the history table is intended for audit, analysis, and UI display.

During recovery after Worker loss and lease expiration, the unfinished execution row is changed from `RUNNING` to `INTERRUPTED`. The `error_message` records the reason, for example: `Worker lease expired; step execution interrupted and scheduled for retry`. In the same transaction, the Flow Instance is returned to `READY` without changing `current_step`, so the same Step can be executed again. The attempt has already started and is counted in `step_attempt_count`.

---

## 12. Flow Lifecycle Example

Example lifecycle for `SEARCH_MOVIE`:

1. Create a `flow_instance` with status `READY` and `current_step = FIND_ON_KINOPOISK`.
2. Store request attributes in `flow_attr`.
3. The Worker starts a work-claim transaction.
4. In that same transaction, the claim operation selects this eligible `flow_instance`, locks its bucket row, acquires the bucket lease, and returns the selected instance with its lease data.
5. The Worker passes the claimed instance to `FlowRunner`.
6. The Runner marks the instance `RUNNING`, creates a history row, loads attributes, and resolves `SearchMovieFlow` by its `FlowType` (`SEARCH_MOVIE`).
7. The Flow executes `FIND_ON_KINOPOISK`.
8. The found data is placed into `FlowContext` as typed attribute Value Objects.
9. The repository atomically saves the attributes, sets `current_step = SEND_CHAT_MSG`, sets `status = READY`, resets `step_attempt_count`, and increments the optimistic-lock `version`.
10. The same Runner invocation starts `SEND_CHAT_MSG` using the freshly persisted instance state and newly loaded attributes.
11. After sending the message successfully, the Flow returns `StepResult.complete()` and the instance is persisted with status `COMPLETED`.

One Runner invocation may execute multiple consecutive Steps. Each Step is started and persisted in a separate short transaction, so the engine does not hold a long-running database transaction for the entire Flow.

---

## 13. Architectural Invariants

The following rules are mandatory for correct engine operation:

1. Flow Instance state is stored in the database, not in Java singleton fields.
2. Flow classes are stateless with respect to individual instances.
3. The implementation is resolved using `flow_type` only; no Flow version is stored or used.
4. A Runner invocation executes consecutive Steps until it reaches `COMPLETE`, `WAIT`, `RETRY`, `FAIL`, or loses execution ownership.
5. Attribute changes and Flow state changes are persisted atomically.
6. Result persistence validates `flow_instance.version` (optimistic locking).
7. Result persistence validates bucket ownership and `fencing_token`.
8. External operations are designed to tolerate repeated execution.
9. A bucket has no more than one current Worker owner at a time.
10. Unfinished Flow Instances remain eligible for recovery after Worker or lease loss.
11. `business_key` and `flow_type` are different concepts: the former identifies a business entity, the latter identifies a process implementation.
12. The bucket count is fixed at 16 and is defined by the `BUCKET_COUNT` code constant.
13. `virtual_bucket_id` is calculated deterministically as `floorMod(business_key.hashCode(), 16)`.
14. Instances within a bucket are processed sequentially by `created_at ASC, id ASC`; `id` is a sequence-generated `BIGINT` tie-breaker.
15. The lease duration is 60 seconds and is renewed every 30 seconds.
16. A bucket is released after the Worker processes the entire claimed batch.
17. `READY` is the only non-running, non-terminal executable status; `next_execution_at` controls when a `READY` instance is eligible for selection.
18. Each Flow defines one RetryPolicy; all its Steps use that policy without per-Step overrides.
19. Every Step execution attempt is recorded in `flow_step_execution`.
20. For a critical non-retryable error, the Flow returns `StepResult.fail(...)`; the Runner does not schedule a retry.
21. For `RETRY`, the Runner applies the Flow RetryPolicy; when attempts are exhausted, the instance moves to `FAILED`.
22. If a Worker is lost and the lease expires, an unfinished `RUNNING` Step is marked `INTERRUPTED` with an explanatory history entry, and the Flow Instance returns to `READY` for another attempt of the same Step.
23. Terminal Flow Instances are archived by a separate process together with their execution history; active instances are never archived.
24. A new Flow implementation is introduced under a new unique `flow_type`; existing instances retain their original type. No Flow implementation version field exists.
25. Domain entities and Flow APIs use validated Value Objects (including `FlowType` and typed attribute Value Objects) rather than raw primitives for domain concepts.
26. Database entity identifiers use sequence-generated `BIGINT` values; UUID identifiers are not used for Flow Instance or Step execution records.
27. The initial work-claim transaction selects eligible Flow Instances and acquires the leases for their associated Virtual Buckets together.

---

## 14. First-Release Decisions

| Area | Decision |
|---|---|
| Database | PostgreSQL |
| Database entity identifiers | `BIGINT` generated by PostgreSQL identity/sequence columns |
| Flow implementation identifier | `flow_type`; no Flow version |
| Flow implementation | Java class |
| Registration | Spring `FlowRegistry` |
| Registry key | `FlowType` Value Object (persisted as `flow_type VARCHAR`) |
| Step definition | Methods in the concrete Flow class |
| Process state | `flow_instance` |
| Attributes | Separate `flow_attr` table |
| Attribute types | `StringAttr`, `IntegerAttr`, `DecimalAttr`, and `JsonAttr`; stored in `TEXT`, `INTEGER`, `NUMERIC`, and `JSONB` respectively |
| Integer attribute database type | `INTEGER` |
| Decimal attribute database type | `NUMERIC` |
| Execution granularity | Multiple consecutive Steps per Runner invocation, stopping on terminal/delayed/retry action |
| Concurrency | 16 Virtual Buckets, fixed code constant |
| Locking | 60-second lease in `bucket_lock`; heartbeat every 30 seconds |
| Stale Worker protection | Fencing token |
| Stale instance update protection | Optimistic-lock `version` |
| Delayed execution | `READY` plus `next_execution_at`; Worker selects it when the timestamp is due |
| Retries | One RetryPolicy per Flow; shared by all Steps; diagnostics in `flow_instance` |
| Step history | `flow_step_execution`, required in the first release |
| Archive | `flow_instance_archive`, `flow_attr_archive`, `flow_step_execution_archive`; archive after retention period |
| Flow definitions in database | Not required |
| Multi-tenancy | Not supported in the first release |
| Bucket assignment | `floorMod(businessKey.value().hashCode(), 16)`; calculated from the `BusinessKey` Value Object |
| Ordering within bucket | `created_at ASC, id ASC`; sequential execution |
| Bucket release | After processing the entire claimed batch |
| Flow evolution | Add a new Flow class with a new unique `flow_type` |

---

## 15. Archiving and Open Questions

### 15.1. Archiving Completed Flow Instances

The architecture must provide separate archival storage for Flow Instances after a configurable retention period. A separate background process performs archival and moves a terminal `flow_instance` together with its Step execution history. The goal is to prevent unbounded growth of operational tables while retaining the ability to analyze and display Flow history.

The conceptual archive tables are:

- `flow_instance_archive` — archived Flow Instance record, preserving the original sequence-generated `BIGINT` identifier and fields, and adding an archive timestamp;
- `flow_attr_archive` — archived attributes, preserving the full instance context;
- `flow_step_execution_archive` — all Step execution history rows for the archived instance, preserving their original sequence-generated `BIGINT` identifiers.

The transfer must be transactionally consistent: archive data must be safely persisted before corresponding rows are deleted from operational tables. The retention period, final archive schemas, batch-transfer strategy, and whether the UI reads operational and archive data through one repository or separate queries remain to be defined.

Terminal statuses eligible for archival are `COMPLETED`, `FAILED`, and `CANCELLED`. Instances in `READY` or `RUNNING` must never be archived.

### 15.2. Open Questions

1. **RetryPolicy values:** define `maxAttempts`, `initialDelay`, `multiplier`, and `maxDelay`.
2. **Archive retention period:** how long after entering a terminal status should a Flow Instance be moved to the archive?
3. **History access:** should the UI/API transparently read operational and archive tables through a common repository, or should archive access use a separate query path?
4. **Archive contents:** confirm that `flow_attr` must be moved together with `flow_instance` and `flow_step_execution` (the current architectural assumption is yes).
5. **Recovery frequency:** the recovery behavior after lease expiration is defined; determine whether recovery frequency or the number of recoveries per instance should be limited.

---

## 16. Summary

Universal Flow Engine consists of shared execution infrastructure and a set of concrete Java Flow classes.

PostgreSQL stores Flow Instance state, typed attributes, Step execution history, and virtual-bucket leases. A single transactional work-claim operation selects eligible Flow Instances and acquires the corresponding bucket leases. Workers distribute execution across buckets. `FlowRunner` executes consecutive Steps in one invocation using a fresh persisted Flow Instance snapshot between Steps, `FlowRegistry` resolves the implementation by `FlowType`, and `FlowContext` exposes validated domain Value Objects and typed attributes to business logic. Database entity identifiers are sequence-generated `BIGINT` values.

This design provides durable execution and recovery after application or Worker restarts. It does not require a DSL or database-stored process definitions. It leaves room for future support for external events, richer retry behavior, and other capabilities as requirements emerge. Step execution history is included in the first release, and archival of terminal instances together with their history is part of the intended architecture; retention and implementation details remain open.
