-- V2: Universal Flow Engine core tables (spec 003-flow-engine v1.2, section 4).
-- DDL and Constraints: DB-001 .. DB-011, DB-013, DB-014.
--
-- The script is idempotent: tables use CREATE TABLE IF NOT EXISTS, indexes
-- CREATE INDEX IF NOT EXISTS, constraints are dropped (IF EXISTS) and
-- re-added unconditionally, and the bucket seed only fills missing bucket
-- ids. Safe to run against an empty database, an already-migrated database,
-- or a database at the previous schema version (V1).

-- DB-001, DB-002: bucket lease + fencing token table.
CREATE TABLE IF NOT EXISTS bucket_lock (
    bucket_id       INTEGER PRIMARY KEY,
    locked_by       VARCHAR(100),
    locked_until    TIMESTAMPTZ,
    fencing_token   BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE bucket_lock DROP CONSTRAINT IF EXISTS chk_bucket_lock_owner;
ALTER TABLE bucket_lock
    ADD CONSTRAINT chk_bucket_lock_owner
        CHECK ((locked_by IS NULL AND locked_until IS NULL)
            OR (locked_by IS NOT NULL AND locked_until IS NOT NULL));

ALTER TABLE bucket_lock DROP CONSTRAINT IF EXISTS chk_bucket_lock_fencing_token;
ALTER TABLE bucket_lock
    ADD CONSTRAINT chk_bucket_lock_fencing_token
        CHECK (fencing_token >= 0);

-- DB-003: seed exactly 16 buckets with ids 0..15; only fills missing rows,
-- so re-running the script against a seeded database inserts nothing.
INSERT INTO bucket_lock (bucket_id)
SELECT g
FROM generate_series(0, 15) AS g
WHERE NOT EXISTS (SELECT 1 FROM bucket_lock bl WHERE bl.bucket_id = g);

-- DB-004, DB-014: flow_instance with BIGINT GENERATED ALWAYS AS IDENTITY.
-- The identity sequence (flow_instance_id_seq) is owned by the table and
-- created implicitly; no standalone sequence is required.
CREATE TABLE IF NOT EXISTS flow_instance (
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
    last_error_at       TIMESTAMPTZ
);

ALTER TABLE flow_instance DROP CONSTRAINT IF EXISTS chk_flow_instance_status;
ALTER TABLE flow_instance
    ADD CONSTRAINT chk_flow_instance_status
        CHECK (status IN (
            'READY', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED'
        ));

ALTER TABLE flow_instance DROP CONSTRAINT IF EXISTS chk_flow_instance_version;
ALTER TABLE flow_instance
    ADD CONSTRAINT chk_flow_instance_version
        CHECK (version >= 0);

ALTER TABLE flow_instance DROP CONSTRAINT IF EXISTS chk_flow_instance_step_attempt_count;
ALTER TABLE flow_instance
    ADD CONSTRAINT chk_flow_instance_step_attempt_count
        CHECK (step_attempt_count >= 0);

ALTER TABLE flow_instance DROP CONSTRAINT IF EXISTS fk_flow_instance_bucket;
ALTER TABLE flow_instance
    ADD CONSTRAINT fk_flow_instance_bucket
        FOREIGN KEY (virtual_bucket_id)
        REFERENCES bucket_lock(bucket_id);

CREATE TABLE IF NOT EXISTS flow_attr (
    flow_id       BIGINT NOT NULL,
    code          VARCHAR(100) NOT NULL,

    str_value      TEXT,
    integer_value  INTEGER,
    decimal_value  NUMERIC,
    json_value     JSONB,

    PRIMARY KEY (flow_id, code)
);

ALTER TABLE flow_attr DROP CONSTRAINT IF EXISTS fk_flow_attr_flow_instance;
ALTER TABLE flow_attr
    ADD CONSTRAINT fk_flow_attr_flow_instance
        FOREIGN KEY (flow_id)
        REFERENCES flow_instance(id)
        ON DELETE CASCADE;

ALTER TABLE flow_attr DROP CONSTRAINT IF EXISTS chk_flow_attr_value;
ALTER TABLE flow_attr
    ADD CONSTRAINT chk_flow_attr_value
        CHECK (num_nonnulls(str_value, integer_value, decimal_value, json_value) = 1);

-- DB-008, DB-009, DB-014: step execution history with BIGINT identity.
-- The identity sequence (flow_step_execution_id_seq) is owned by the table.
CREATE TABLE IF NOT EXISTS flow_step_execution (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    flow_id      BIGINT NOT NULL,
    step         VARCHAR(100) NOT NULL,
    attempt      INTEGER NOT NULL,
    status       VARCHAR(20) NOT NULL,
    started_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    duration_ms  INTEGER,
    error_message TEXT
);

ALTER TABLE flow_step_execution DROP CONSTRAINT IF EXISTS fk_flow_step_execution_flow_instance;
ALTER TABLE flow_step_execution
    ADD CONSTRAINT fk_flow_step_execution_flow_instance
        FOREIGN KEY (flow_id)
        REFERENCES flow_instance(id);

ALTER TABLE flow_step_execution DROP CONSTRAINT IF EXISTS chk_flow_step_execution_attempt;
ALTER TABLE flow_step_execution
    ADD CONSTRAINT chk_flow_step_execution_attempt
        CHECK (attempt > 0);

ALTER TABLE flow_step_execution DROP CONSTRAINT IF EXISTS chk_flow_step_execution_status;
ALTER TABLE flow_step_execution
    ADD CONSTRAINT chk_flow_step_execution_status
        CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'WAITING', 'INTERRUPTED'));

-- DB-010: stable history ordering (flow_id, started_at, id).
CREATE INDEX IF NOT EXISTS idx_flow_step_execution_flow_started
    ON flow_step_execution (flow_id, started_at, id);

-- DB-011: primary index for selecting ready work.
CREATE INDEX IF NOT EXISTS idx_flow_instance_ready
    ON flow_instance (virtual_bucket_id)
    WHERE status = 'READY';

-- DB-012: index on (virtual_bucket_id, next_execution_at) WHERE status='READY'
-- was EVALUATED and NOT created. The work-claim query (spec 5.2) filters on
-- status='READY' and next_execution_at predicates, orders by
-- (created_at ASC, id ASC), and joins bucket_lock by bucket_id PK. No first
-- release query filters or sorts by (virtual_bucket_id, next_execution_at);
-- idx_flow_instance_ready already covers the status='READY' partial set.
-- Deferred: not created without an EXPLAIN justification from real queries.

-- DB-013: no indexes on flow_attr value columns or flow_type were added;
-- every index above is tied to a concrete query (claim selection + history
-- ordering). lookup-by-type index is only created if a real query needs it.
