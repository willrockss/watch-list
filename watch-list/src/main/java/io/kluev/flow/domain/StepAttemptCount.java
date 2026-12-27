package io.kluev.flow.domain;

/**
 * DOM-005: validated step attempt count.
 * <p>
 * Non-negative values only. Counts attempts for the current step; reset when
 * moving to another step via NEXT, preserved when retrying the current step.
 */
public record StepAttemptCount(int value) {

    public StepAttemptCount {
        if (value < 0) {
            throw new IllegalArgumentException("Attempt count must not be negative");
        }
    }
}
