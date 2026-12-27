package io.kluev.flow.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * API-001..API-003: outcome of one Step execution returned by {@link Flow#execute(FlowContext)}.
 * <p>
 * {@code NEXT} transitions to the next Step immediately inside the same Runner
 * invocation. {@code COMPLETE} finishes the instance. {@code WAIT} reschedules
 * the current Step at a caller-chosen future time. {@code RETRY} asks the
 * Runner to apply the Flow-level {@link RetryPolicy} to the current Step.
 * {@code FAIL} terminates the instance without retry.
 * <p>
 * The constructor validates the fields required by each action. Fields that do
 * not apply to an action must be {@code null} (API-002).
 */
public record StepResult(
    Action action,
    StepName nextStep,
    Instant nextExecutionAt,
    ErrorMessage error
) {

    /** API-001: closed set of Step outcomes. */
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
            case NEXT -> {
                Objects.requireNonNull(nextStep, "NEXT requires nextStep");
                rejectNonNull(nextExecutionAt, "NEXT must not set nextExecutionAt");
                rejectNonNull(error, "NEXT must not set error");
            }
            case COMPLETE -> {
                rejectNonNull(nextStep, "COMPLETE must not set nextStep");
                rejectNonNull(nextExecutionAt, "COMPLETE must not set nextExecutionAt");
                rejectNonNull(error, "COMPLETE must not set error");
            }
            case WAIT -> {
                Objects.requireNonNull(nextExecutionAt, "WAIT requires nextExecutionAt");
                rejectNonNull(nextStep, "WAIT must not set nextStep");
                rejectNonNull(error, "WAIT must not set error");
            }
            case RETRY -> {
                Objects.requireNonNull(error, "RETRY requires error");
                rejectNonNull(nextStep, "RETRY must not set nextStep");
                rejectNonNull(nextExecutionAt, "RETRY must not set nextExecutionAt");
            }
            case FAIL -> {
                Objects.requireNonNull(error, "FAIL requires error");
                rejectNonNull(nextStep, "FAIL must not set nextStep");
                rejectNonNull(nextExecutionAt, "FAIL must not set nextExecutionAt");
            }
        }
    }

    private static void rejectNonNull(Object value, String message) {
        if (value != null) {
            throw new IllegalArgumentException(message);
        }
    }

    /** API-003: advance to the given Step immediately. */
    public static StepResult next(StepName step) {
        Objects.requireNonNull(step, "nextStep must not be null");
        return new StepResult(Action.NEXT, step, null, null);
    }

    /** API-003: complete the Flow instance. */
    public static StepResult complete() {
        return new StepResult(Action.COMPLETE, null, null, null);
    }

    /** API-003: reschedule the current Step at the given instant. */
    public static StepResult waitUntil(Instant at) {
        Objects.requireNonNull(at, "nextExecutionAt must not be null");
        return new StepResult(Action.WAIT, null, at, null);
    }

    /** API-003: retryable business/integration error; the Runner applies the RetryPolicy. */
    public static StepResult retry(ErrorMessage error) {
        Objects.requireNonNull(error, "error must not be null");
        return new StepResult(Action.RETRY, null, null, error);
    }

    /** API-003: non-retryable failure; the instance moves to FAILED immediately. */
    public static StepResult fail(ErrorMessage error) {
        Objects.requireNonNull(error, "error must not be null");
        return new StepResult(Action.FAIL, null, null, error);
    }
}
