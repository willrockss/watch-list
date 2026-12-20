# Universal Flow Engine — Detailed Implementation Backlog

Based on `Universal Flow Engine — Technical Specification`, version 1.2 (Draft).

> **Mandatory quality rule for every code-changing task:** after every logically complete change, the project must compile successfully. Every change must be accompanied by relevant Unit tests. Every bug fix must include a regression Unit test. Compilation and testing must not be postponed until the end of a large phase.
>
> **Major modules** must additionally be covered by full integration / end-to-end tests using `@SpringBootTest`, a real Spring application context, and PostgreSQL. SQL, JSONB, transactions, `FOR UPDATE SKIP LOCKED`, and concurrent access must be tested against PostgreSQL, not only with mocks.

## 0. Engineering Conventions and Definition of Done

- [ ] **DEV-001.** Add the rule that every code change must compile to CONTRIBUTING/README and the Definition of Done.
- [ ] **DEV-002.** Require a Unit test for every new or changed logic branch; require a regression test for every bug fix.
- [ ] **DEV-003.** Identify major modules requiring `@SpringBootTest`: persistence, work claim/bucket leases, Runner/Registry, Worker/heartbeat, recovery, and archival.
- [ ] **DEV-004.** Configure CI to compile production and test code and run Unit tests and Spring Boot tests.
- [ ] **DEV-005.** Document commands for running individual test categories and the complete test suite.
- [ ] **DEV-006.** Separate domain, application, persistence, worker, and configuration packages/layers; do not leak JDBC/Spring types into the domain layer.
- [ ] **DEV-007.** Pin compatible versions of Java, Spring Boot, the PostgreSQL driver, and Jackson 3. Use `tools.jackson.databind.JsonNode` for JSON, not the Jackson 2 package.

## 1. Application Skeleton and Database

- [ ] **SETUP-001.** Create the Spring Boot application, entry point, and basic component-scanning configuration.
- [ ] **SETUP-002.** Configure PostgreSQL through external configuration; do not store secrets in the repository.
- [ ] **SETUP-003.** Add versioned database migrations and ensure the schema can be created on an empty database.
- [ ] **SETUP-004.** Configure an isolated PostgreSQL instance for integration tests and a reproducible data reset procedure.
- [ ] **SETUP-005.** Configure structured logging with `flow_id`, `flow_type`, `bucket_id`, and `worker_id`; do not use logs as a substitute for execution history.

### 1.1. DDL and Constraints

- [ ] **DB-001.** Create `bucket_lock` with `bucket_id INTEGER PK`, `locked_by VARCHAR(100)`, `locked_until TIMESTAMPTZ`, and `fencing_token BIGINT NOT NULL DEFAULT 0`.
- [ ] **DB-002.** Add `bucket_lock` check constraints: owner and expiry must either both be NULL or both be NOT NULL; `fencing_token >= 0`.
- [ ] **DB-003.** Seed exactly 16 buckets with IDs `0..15`; do not make the count configurable in the first release.
- [ ] **DB-004.** Create `flow_instance` with `id BIGINT GENERATED ALWAYS AS IDENTITY`, all fields from the specification, and a foreign key to `bucket_lock`.
- [ ] **DB-005.** Add `flow_instance` constraints: allowed statuses are `READY/RUNNING/COMPLETED/FAILED/CANCELLED`; `version >= 0`; `step_attempt_count >= 0`.
- [ ] **DB-006.** Create `flow_attr` with primary key `(flow_id, code)`, foreign key `ON DELETE CASCADE`, and TEXT/INTEGER/NUMERIC/JSONB columns.
- [ ] **DB-007.** Add `chk_flow_attr_value`: `num_nonnulls(str_value, integer_value, decimal_value, json_value) = 1`.
- [ ] **DB-008.** Create `flow_step_execution` with a BIGINT identity, foreign key, step/attempt/status/timestamps/duration/error fields.
- [ ] **DB-009.** Add history constraints: `attempt > 0`; status must be one of `RUNNING/SUCCEEDED/FAILED/WAITING/INTERRUPTED`.
- [ ] **DB-010.** Create the history index `(flow_id, started_at, id)`.
- [ ] **DB-011.** Create the partial index `flow_instance(virtual_bucket_id) WHERE status='READY'`.
- [ ] **DB-012.** Evaluate whether an index on `(virtual_bucket_id, next_execution_at) WHERE status='READY'` is needed using real queries and EXPLAIN; do not create it without justification.
- [ ] **DB-013.** Do not add indexes on attributes or `flow_type` "just in case"; tie every additional index to a query.
- [ ] **DB-014.** Verify BIGINT identity for `flow_instance.id` and `flow_step_execution.id`; do not use UUIDs for these entity IDs. `locked_by` is a Worker process ID, not a DB ID.
- [ ] **DB-015.** Run migrations against a clean PostgreSQL database and the previous schema version; verify foreign keys, constraints, indexes, and seed data.

## 2. Domain Model and Value Objects

- [ ] **DOM-001.** Implement `FlowType`: non-null, non-blank, maximum length 100.
- [ ] **DOM-002.** Implement `FlowId`: positive long values only.
- [ ] **DOM-003.** Implement `StepName`, `BusinessKey`, and `AttributeCode`: non-null and non-blank.
- [ ] **DOM-004.** Implement `VirtualBucketId`: range `[0, 15]`.
- [ ] **DOM-005.** Implement `StepAttemptCount` and `OptimisticLockVersion`: non-negative values.
- [ ] **DOM-006.** Implement `WorkerId`: non-null/non-blank; align the length constraint with VARCHAR(100).
- [ ] **DOM-007.** Implement `FencingToken`: non-negative long.
- [ ] **DOM-008.** Implement `ErrorMessage`: non-null/non-blank.
- [ ] **DOM-009.** Implement `FlowStatus` with exactly these values: READY, RUNNING, COMPLETED, FAILED, CANCELLED; do not introduce WAITING.
- [ ] **DOM-010.** Implement sealed `AttributeValue`, permitting only `StringAttr`, `IntegerAttr`, `DecimalAttr`, and `JsonAttr`.
- [ ] **DOM-011.** Implement `StringAttr` (String), `IntegerAttr` (Integer), `DecimalAttr` (BigDecimal), and `JsonAttr` (Jackson 3 JsonNode); reject null values.
- [ ] **DOM-012.** Cover every value object with Unit tests: valid value, null/blank (where applicable), boundaries, and out-of-range values.
- [ ] **DOM-013.** Test object, array, scalar, and JSON null node values for `JsonAttr`; distinguish JSON null from SQL NULL.
- [ ] **DOM-014.** Implement `FlowInstance` using value objects and Optional for nullable diagnostic fields.
- [ ] **DOM-015.** Implement bucket calculation: `Math.floorMod(businessKey.value().hashCode(), 16)`.
- [ ] **DOM-016.** Use Unit tests to verify negative hashes, the 0..15 range, and identical bucket assignment for identical business keys.
- [ ] **DOM-017.** Do not add Flow implementation version / `version()` / version-based registry lookup. `OptimisticLockVersion` is only a DB optimistic-lock counter.

## 3. Flow API, StepResult, RetryPolicy, and FlowContext

- [ ] **API-001.** Implement `StepResult.Action`: NEXT, COMPLETE, WAIT, RETRY, FAIL.
- [ ] **API-002.** Validate StepResult: NEXT requires `nextStep`; WAIT requires `nextExecutionAt`; RETRY/FAIL require `error`; fields that do not apply must be null.
- [ ] **API-003.** Implement factories `next`, `complete`, `waitUntil`, `retry`, and `fail`; cover the values of all fields with Unit tests.
- [ ] **API-004.** Implement `RetryPolicy(maxAttempts, initialDelay, multiplier, maxDelay)` and tests for boundary/invalid values once validation rules have been agreed.
- [ ] **API-005.** Implement a separate backoff calculator using `initialDelay`, `multiplier`, and `maxDelay`; test the first delay, growth, and cap.
- [ ] **API-006.** Do not put delay calculation or attempt-counter management in individual Flow implementations.
- [ ] **API-007.** Implement `FlowContext`, copying the input Map; the context belongs to a single execution and must not be stored in a Flow singleton field.
- [ ] **API-008.** Implement typed getters `getStringAttr/getIntegerAttr/getDecimalAttr/getJsonAttr`, returning Optional of the corresponding value object.
- [ ] **API-009.** Use Unit tests to verify missing attributes and attempts to read an attribute using the wrong type; do not perform implicit conversions.
- [ ] **API-010.** Implement only typed `put(AttributeCode, StringAttr/IntegerAttr/DecimalAttr/JsonAttr)`; do not add `put(..., Object)`.
- [ ] **API-011.** Return an immutable snapshot (`Map.copyOf`) from `attributes()`; test that external modification is impossible.

## 4. Persistence Layer and Transactional Guarantees

- [ ] **PERSIST-001.** Define repository contracts and the mapping boundary: SQL/JDBC types must be converted to value objects before entering the domain layer.
- [ ] **PERSIST-002.** Implement the `flow_instance` -> `FlowInstance` mapper, including enums, timestamps, nullable diagnostics, and optimistic version.
- [ ] **PERSIST-003.** Implement the reverse `FlowInstance` -> SQL parameters mapper; add round-trip Unit tests.
- [ ] **PERSIST-004.** Implement the `flow_attr` -> typed `AttributeValue` mapper based on the single populated column.
- [ ] **PERSIST-005.** Implement the reverse `AttributeValue` -> four SQL columns mapper, with exactly one column populated.
- [ ] **PERSIST-006.** Use Unit tests to cover all attribute types, BigDecimal precision, JSON object/array/scalar values, and invalid states.
- [ ] **PERSIST-007.** Implement `loadAttributes(FlowId)`; use a Spring Boot Test against PostgreSQL to verify an empty set and all attribute types.
- [ ] **PERSIST-008.** Implement atomic creation of a Flow Instance and its initial attributes; the ID is generated by PostgreSQL identity. Add a Spring Boot Test for create/read round-trip.
- [ ] **PERSIST-009.** Implement `startStep` in a short transaction: lease/version validation, RUNNING status, attempt increment, RUNNING history row, and version increment.
- [ ] **PERSIST-010.** Add a Spring Boot Test for `startStep`: all changes are atomic; lease/version rejection leaves no partial writes.
- [ ] **PERSIST-011.** Implement `saveResult` in one transaction: attributes, current_step, status, timestamps, retry diagnostics, version, and history finalization.
- [ ] **PERSIST-012.** Inside `saveResult`, validate the expected optimistic version, `locked_by`, `fencing_token`, and lease validity at save time.
- [ ] **PERSIST-013.** Add a Spring Boot Test verifying that an optimistic-lock or lease conflict rolls back the entire result, including attributes and history.
- [ ] **PERSIST-014.** Treat an UPDATE affecting zero rows as a stale snapshot; add Unit tests for optimistic update outcomes.
- [ ] **PERSIST-015.** Implement history finalization with `completed_at`, `duration_ms`, `error_message`, and the final status.
- [ ] **PERSIST-016.** Implement persistence of an unexpected RuntimeException as FAILED without retry; close the history row. **API clarification required:** the Runner example calls `saveUnexpectedFailure`, but this method is absent from the `FlowRepository` interface.
- [ ] **PERSIST-017.** Add a Spring Boot Test verifying rollback when each stage of `saveResult` fails.
- [ ] **PERSIST-018.** Add a Spring Boot Test against PostgreSQL for NUMERIC and JSONB round-trip, including JSON null and SQL NULL.

## 5. Work Claim and Virtual Bucket Leases

- [ ] **CLAIM-001.** Implement `ExecutionLease(bucketId, workerId, fencingToken, expiresAt)`.
- [ ] **CLAIM-002.** Implement `ClaimedFlowInstance` and `ClaimedBatch`; add Unit tests for data correctness and ordering.
- [ ] **CLAIM-003.** Select only READY instances where `next_execution_at IS NULL OR <= statement_timestamp()` and the bucket lease is absent or expired.
- [ ] **CLAIM-004.** Sort the selection by `created_at ASC, id ASC`; LIMIT applies to the number of instances, not distinct buckets.
- [ ] **CLAIM-005.** Execute the eligible-instance SELECT and `FOR UPDATE OF b SKIP LOCKED` for bucket rows in one transaction.
- [ ] **CLAIM-006.** Claim each distinct bucket only once: owner=worker, lease=60 seconds, increment `fencing_token`.
- [ ] **CLAIM-007.** Return the selected instance snapshots together with the lease/fencing token from the same transaction; the Runner must not perform a second initial lookup.
- [ ] **CLAIM-008.** Implement `claimReadyInstances(workerId, limit)` as one atomic operation; add a Spring Boot Test against PostgreSQL.
- [ ] **CLAIM-009.** Verify multiple instances in one bucket: one lease/token per bucket, instances are ordered and executed sequentially.
- [ ] **CLAIM-010.** Implement heartbeat: renew the lease for another 60 seconds every 30 seconds.
- [ ] **CLAIM-011.** Perform renewal only when `bucket_id`, `locked_by`, and `fencing_token` match; add Unit and Spring Boot Tests for stale owner/token cases.
- [ ] **CLAIM-012.** Implement release after batch processing, conditional on `bucket_id`, `locked_by`, and `fencing_token`; reset `locked_by/locked_until`.
- [ ] **CLAIM-013.** Add a Spring Boot Test proving that an old Worker cannot renew or release a lease owned by a new Worker.
- [ ] **CLAIM-014.** When a lease is lost, the Worker must not start additional instances from that bucket; the Runner must not commit a stale result.
- [ ] **CLAIM-015.** Add a concurrent Spring Boot Test with multiple Workers: each bucket has one current owner, while different buckets can be processed independently.

## 6. FlowRegistry and FlowRunner

- [ ] **RUN-001.** Implement the abstract Flow API with `type()`, `retryPolicy()`, and `execute(FlowContext)`.
- [ ] **RUN-002.** Implement Spring `FlowRegistry`: collect all Flow beans and index them by unique FlowType.
- [ ] **RUN-003.** Duplicate FlowTypes must prevent application startup; verify with a Spring Boot Test using conflicting beans.
- [ ] **RUN-004.** An unknown FlowType must produce a clear IllegalStateException; add a Unit test.
- [ ] **RUN-005.** Implement the beginning of `FlowRunner.run(ClaimedFlowInstance)`: extract instance+lease, skip non-READY instances, and resolve the Flow by type.
- [ ] **RUN-006.** Implement the Step loop: `startStep` -> load attributes -> create a new FlowContext -> `flow.execute`.
- [ ] **RUN-007.** Verify that `flow.execute` does not return null; treat null as a programming failure.
- [ ] **RUN-008.** For NEXT, save the result and continue within the same Runner invocation, using only the fresh FlowInstance returned by the repository.
- [ ] **RUN-009.** Before the next Step, reload attributes and create a new FlowContext.
- [ ] **RUN-010.** For COMPLETE, save COMPLETED and stop the invocation.
- [ ] **RUN-011.** For WAIT, keep current_step, save READY plus the specified future `next_execution_at`, and stop the invocation; WAIT is not a retry.
- [ ] **RUN-012.** For RETRY, apply the Flow-level RetryPolicy; if attempts remain, save READY plus the calculated `next_execution_at`; if exhausted, save FAILED.
- [ ] **RUN-013.** For FAIL, immediately save FAILED without retry.
- [ ] **RUN-014.** Persist a RuntimeException from `flow.execute` as a terminal technical failure; do not retry. Do not catch JVM-fatal Error as an ordinary failure.
- [ ] **RUN-015.** Do not convert persistence, optimistic-lock, or lease-validation failures into business RETRY/FAIL outcomes.
- [ ] **RUN-016.** Continue only if the repository returns a fresh READY instance after NEXT; do not use the stale claimed snapshot.
- [ ] **RUN-017.** Use Unit tests to cover every Action, call order, errors, and loop termination.
- [ ] **RUN-018.** Add a full Runner `@SpringBootTest`: Spring context + Registry + Runner + repositories + PostgreSQL; multiple Steps, typed attributes, history, and final state, without a mocked repository.

## 7. Retry, Diagnostics, and Idempotency

- [ ] **RETRY-001.** Increment `step_attempt_count` whenever a Step attempt starts.
- [ ] **RETRY-002.** Reset the attempt count when moving to another Step through NEXT; do not reset it when retrying the current Step.
- [ ] **RETRY-003.** Verify that maxAttempts includes the initial execution.
- [ ] **RETRY-004.** On RETRY, persist `last_failed_step`, `last_error`, `last_error_at`, and the scheduling timestamp.
- [ ] **RETRY-005.** When attempts are exhausted, transition the instance to FAILED and record retry exhaustion.
- [ ] **RETRY-006.** Document the distinction between expected business/integration errors (Flow -> RETRY/FAIL), unexpected RuntimeException (terminal technical failure), and infrastructure failures (abort invocation).
- [ ] **RETRY-007.** Implement backoff using `initialDelay/multiplier/maxDelay` and cover the delay sequence and cap with Unit tests.
- [ ] **RETRY-008.** Document that an external side effect may be repeated after a crash between the external call and commit; exactly-once execution is not guaranteed.
- [ ] **RETRY-009.** Provide an idempotency key in the form `flowId + ":" + currentStep` for integrations that support idempotency.
- [ ] **RETRY-010.** Do not introduce a per-Step RetryPolicy: one policy per Flow, shared by all Steps.

## 8. Worker Orchestration

- [ ] **WORKER-001.** Implement the process WorkerId and its validation.
- [ ] **WORKER-002.** Implement the batch-fetch loop through WorkClaimRepository; do not select instances in a separate query after claiming.
- [ ] **WORKER-003.** Execute claimed instances sequentially, respecting `created_at/id` ordering and ordering within each bucket.
- [ ] **WORKER-004.** Maintain heartbeat while the Runner is executing Steps.
- [ ] **WORKER-005.** If a lease is lost, do not start subsequent instances from that bucket; unstarted instances remain READY.
- [ ] **WORKER-006.** Release buckets after processing the entire claimed batch; release must always be conditional on owner and token.
- [ ] **WORKER-007.** Handle a partial batch when the Worker stops or fails: unprocessed Flow Instances remain READY and become available after release/expiry.
- [ ] **WORKER-008.** Add a full `@SpringBootTest` for Worker + claim + Runner against PostgreSQL: multiple buckets, multiple instances, ordering, execution, heartbeat/release, and final statuses.

## 9. Recovery After Worker Loss

- [ ] **REC-001.** Allow recovery only after the previous lease has expired and a new Worker owns the bucket with the current fencing token.
- [ ] **REC-002.** Find an unfinished `flow_step_execution` with RUNNING status for the instance.
- [ ] **REC-003.** Change the history row to INTERRUPTED; populate `completed_at`, `duration_ms`, and an explanatory `error_message`.
- [ ] **REC-004.** Change `flow_instance` to READY without changing current_step or attempt count; increment version.
- [ ] **REC-005.** Perform recovery atomically in one transaction; verify rollback with a Spring Boot Test.
- [ ] **REC-006.** Prevent a Worker without the current owner/token from performing recovery; add a Spring Boot Test.
- [ ] **REC-007.** Add an end-to-end `@SpringBootTest`: Worker crash -> lease expiry -> recovery -> re-execution of the same Step -> new history row.
- [ ] **REC-008.** Make a separate decision on whether to limit recovery frequency/count; do not introduce a limit without approval.

## 10. Example Flows

- [ ] **FLOW-001.** Implement `MarkAsWatchedFlow` as a stateless Spring bean with type `MARK_AS_WATCHED`.
- [ ] **FLOW-002.** Implement `MARK_WATCHED`: read USER_ID/MOVIE_ID as StringAttr, call MovieService, and return NEXT to SEND_NOTIFICATION.
- [ ] **FLOW-003.** Implement `SEND_NOTIFICATION`: read USER_ID, call NotificationService, and return COMPLETE.
- [ ] **FLOW-004.** Add Unit tests for both Steps: input data, service calls, NEXT/COMPLETE, and missing required attributes.
- [ ] **FLOW-005.** Implement `SearchMovieFlow` as a stateless Spring bean with type `SEARCH_MOVIE`.
- [ ] **FLOW-006.** Implement `FIND_ON_KINOPOISK`: read MOVIE_TITLE and call KinopoiskService; return FAIL if no movie is found; on success, store FOUND_MOVIE_ID/TITLE/URL as StringAttr and return NEXT.
- [ ] **FLOW-007.** Implement `SEND_CHAT_MSG`: read CHAT_ID and the found movie attributes, send a message through ChatService, and return COMPLETE.
- [ ] **FLOW-008.** Add Unit tests for both Steps: found/not found, attribute types, message format, and transitions.
- [ ] **FLOW-009.** Add an `@SpringBootTest` for each example, from instance creation to terminal state, verifying the database and history.

## 11. Step Execution History

- [ ] **HIST-001.** Create a separate history row with RUNNING status whenever a Step starts.
- [ ] **HIST-002.** On success, update the row to SUCCEEDED with completion time and duration.
- [ ] **HIST-003.** Record a retryable failed attempt as FAILED, even though the Flow Instance remains READY.
- [ ] **HIST-004.** Record WAIT as history status WAITING, while the Flow Instance remains READY.
- [ ] **HIST-005.** Record FAIL and unexpected RuntimeException as FAILED.
- [ ] **HIST-006.** During recovery, change an unfinished RUNNING row to INTERRUPTED.
- [ ] **HIST-007.** Verify stable history ordering by `flow_id, started_at, id`; add a Spring Boot Test against PostgreSQL.

## 12. Archival

- [ ] **ARCH-001.** Approve the retention period before implementation; the specification does not define a value.
- [ ] **ARCH-002.** Approve the `flow_instance_archive` DDL, preserving the original BIGINT ID and fields and adding an archive timestamp.
- [ ] **ARCH-003.** Approve the `flow_attr_archive` DDL; the current architectural assumption is to move all attributes.
- [ ] **ARCH-004.** Approve the `flow_step_execution_archive` DDL, preserving the original BIGINT IDs and the full history.
- [ ] **ARCH-005.** Select only terminal statuses COMPLETED/FAILED/CANCELLED older than the retention period; never archive READY/RUNNING.
- [ ] **ARCH-006.** Move the instance + attributes + history to the archive, guaranteeing that "archive data is written before operational rows are deleted".
- [ ] **ARCH-007.** Add a Spring Boot Test proving that a failure at any transfer stage does not cause data loss or partial archival.
- [ ] **ARCH-008.** Approve the batch-transfer strategy and batch size; do not make assumptions independently.
- [ ] **ARCH-009.** Implement a separate background archival process.
- [ ] **ARCH-010.** Decide whether to use one repository for operational/archive data or a separate read path for UI/API.
- [ ] **ARCH-011.** Add a full archival-lifecycle `@SpringBootTest`: a terminal instance with attributes/history is moved; READY/RUNNING instances remain untouched.

## 13. End-to-End Tests for Architectural Invariants

- [ ] **E2E-001.** Happy path: create -> claim -> start -> NEXT -> next Step -> COMPLETE; verify all tables.
- [ ] **E2E-002.** WAIT: before `next_execution_at`, claim does not return the instance; after the deadline, it does.
- [ ] **E2E-003.** RETRY followed by success: verify READY, scheduling, attempt count, and history for both attempts.
- [ ] **E2E-004.** Retry exhaustion: after maxAttempts, FAILED status, diagnostics, and history are correct.
- [ ] **E2E-005.** FAIL: terminal status with no subsequent execution.
- [ ] **E2E-006.** Unexpected RuntimeException: terminal technical failure without retry.
- [ ] **E2E-007.** Optimistic lock conflict: stale snapshot is rejected; no partial attributes/history writes occur.
- [ ] **E2E-008.** Stale Worker: an old fencing token cannot save a result or release the new owner's lease.
- [ ] **E2E-009.** Recovery: RUNNING -> INTERRUPTED + READY on the same Step -> retry attempt.
- [ ] **E2E-010.** Multiple instances in one bucket: one lease, sequential order `created_at ASC, id ASC`.
- [ ] **E2E-011.** Bucket assignment: based only on business_key; the same business_key across different Flow types maps to the same bucket.
- [ ] **E2E-012.** Multiple Workers: one current owner per bucket; different buckets can execute independently.
- [ ] **E2E-013.** NEXT executes consecutive Steps within one Runner invocation; stop on COMPLETE/WAIT/RETRY/FAIL/lost lease.
- [ ] **E2E-014.** Verify the absence of tenant_id, DB FlowDefinition/FlowStep, DSL, Flow implementation version, and per-Step RetryPolicy in the first release.

## 14. Documentation and Release Gate

- [ ] **DOC-001.** Document how to add a new Flow: unique FlowType, stateless bean, Step dispatch, typed attributes, and one shared RetryPolicy.
- [ ] **DOC-002.** Document the classification of business, technical, and infrastructure errors.
- [ ] **DOC-003.** Document external-effect idempotency and the absence of an exactly-once guarantee.
- [ ] **DOC-004.** Document first-release parameters: 16 buckets, 60-second lease, 30-second heartbeat.
- [ ] **DOC-005.** Document FlowStatus and history statuses, including the distinction between READY and WAITING.
- [ ] **DOC-006.** Document recovery, diagnostics, and archival.
- [ ] **REL-001.** All migrations run successfully against a clean PostgreSQL database.
- [ ] **REL-002.** All Unit tests pass; all major modules are covered by full `@SpringBootTest` tests.
- [ ] **REL-003.** Full compilation of production and test code succeeds.
- [ ] **REL-004.** Atomicity of claim, saveResult, and recovery is confirmed by tests.
- [ ] **REL-005.** Lease renewal/release are protected by owner and fencing token; optimistic locking is verified.
- [ ] **REL-006.** RETRY/WAIT/FAIL/technical failure/infrastructure failure have distinct behavior.
- [ ] **REL-007.** Example Flows and the archival lifecycle are covered by end-to-end tests.
- [ ] **REL-008.** All 27 architectural invariants from the specification are verified by tests, review, or documented constraints.

## 15. Open Decisions — Do Not Replace with Assumptions

- [ ] **DEC-001.** Approve `maxAttempts`, `initialDelay`, `multiplier`, and `maxDelay` for RetryPolicy.
- [ ] **DEC-002.** Approve the retention period for archival.
- [ ] **DEC-003.** Choose one repository for operational/archive history or a separate read path.
- [ ] **DEC-004.** Confirm moving `flow_attr` to the archive together with the instance and history (this is currently an architectural assumption).
- [ ] **DEC-005.** Decide whether recovery frequency/count is limited.
- [ ] **DEC-006.** Approve the batch-transfer strategy and archival batch size.
- [ ] **DEC-007.** Add/agree on `saveUnexpectedFailure`, which is used in the Runner example but absent from the `FlowRepository` interface.
- [ ] **DEC-008.** Approve the exact backoff formula and first-delay numbering.
- [ ] **DEC-009.** Agree on the Worker batch limit: the SQL example shows LIMIT 100, while the API accepts `limit`.

## First-Release Scope Boundaries

- Do not include DSL, database FlowDefinition/FlowStep, multi-tenancy, Flow dependencies, generic saga/compensation, a separate lock per Flow Instance, or external-event wake-up.
- A new Flow implementation is registered under a new unique `flow_type`; there is no automatic migration of existing instances.
- `WAITING` exists only as a history status; the lifecycle status remains READY with `next_execution_at`.
- Archival is part of the target architecture, but its retention/schema/batch/read-path require prior decisions.
