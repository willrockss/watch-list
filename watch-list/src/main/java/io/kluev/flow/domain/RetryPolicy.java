package io.kluev.flow.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * API-004 / RETRY-010: one Flow-level retry policy shared by all Steps.
 * <p>
 * {@code maxAttempts} is the maximum number of executions of the current Step,
 * <em>including</em> the initial execution (RETRY-003). The counter is reset
 * when the Flow advances via {@code NEXT} (RETRY-002) and is not managed by
 * individual Flow implementations (API-006).
 * <p>
 * The numerical rules below are the baseline agreed for this implementation:
 * {@code maxAttempts >= 1}; {@code initialDelay} and {@code maxDelay} positive,
 * with {@code maxDelay >= initialDelay}; {@code multiplier} finite and
 * {@code >= 1.0} (a multiplier of exactly 1.0 yields constant backoff).
 * Delay calculation itself lives in {@link BackoffCalculator} (API-005).
 */
public record RetryPolicy(
    int maxAttempts,
    Duration initialDelay,
    double multiplier,
    Duration maxDelay
) {

    public RetryPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1 (includes the initial execution)");
        }
        BackoffCalculator.validate(initialDelay, multiplier, maxDelay);
    }

    /** API-005: the backoff calculator derived from this policy's parameters. */
    public BackoffCalculator backoff() {
        return new BackoffCalculator(initialDelay, multiplier, maxDelay);
    }
}
