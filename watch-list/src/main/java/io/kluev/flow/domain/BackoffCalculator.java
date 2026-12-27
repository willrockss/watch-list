package io.kluev.flow.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * API-005 / RETRY-007: pure exponential-backoff calculator.
 * <p>
 * Deliberately kept out of individual Flow implementations (API-006) and out of
 * {@link RetryPolicy}'s persistence concerns. The Runner owns attempt counting;
 * this class only maps a 1-based retry attempt number to a capped delay:
 * <pre>
 * delay(n) = min(initialDelay * multiplier^(n-1), maxDelay)
 * </pre>
 * The first retry attempt ({@code n = 1}) therefore yields {@code initialDelay}.
 */
public final class BackoffCalculator {

    private final Duration initialDelay;
    private final double multiplier;
    private final Duration maxDelay;

    /**
     * API-005: constructs a calculator with the same parameters as {@link RetryPolicy}.
     *
     * @param initialDelay base delay for the first retry attempt; must be positive
     * @param multiplier   multiplicative growth per attempt; finite and {@code >= 1.0}
     * @param maxDelay     hard cap for every computed delay; must be positive and
     *                     not shorter than {@code initialDelay}
     */
    public BackoffCalculator(Duration initialDelay, double multiplier, Duration maxDelay) {
        validate(initialDelay, multiplier, maxDelay);
        this.initialDelay = initialDelay;
        this.multiplier = multiplier;
        this.maxDelay = maxDelay;
    }

    /**
     * Shared validation for {@link RetryPolicy} and this calculator.
     */
    static void validate(Duration initialDelay, double multiplier, Duration maxDelay) {
        Objects.requireNonNull(initialDelay, "initialDelay must not be null");
        if (initialDelay.isZero() || initialDelay.isNegative()) {
            throw new IllegalArgumentException("initialDelay must be positive");
        }
        if (Double.isNaN(multiplier) || Double.isInfinite(multiplier) || multiplier < 1.0) {
            throw new IllegalArgumentException("multiplier must be a finite number >= 1.0");
        }
        Objects.requireNonNull(maxDelay, "maxDelay must not be null");
        if (maxDelay.isZero() || maxDelay.isNegative()) {
            throw new IllegalArgumentException("maxDelay must be positive");
        }
        if (maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalArgumentException("maxDelay must not be shorter than initialDelay");
        }
    }

    /**
     * Delay to wait before retry attempt {@code retryAttempt} (1-based).
     * <p>
     * {@code retryAttempt = 1} returns {@code initialDelay}; later attempts grow
     * by {@code multiplier} and are capped at {@code maxDelay}. Values that
     * would overflow the calculation are capped as well.
     *
     * @throws IllegalArgumentException if {@code retryAttempt < 1}
     */
    public Duration delayFor(int retryAttempt) {
        if (retryAttempt < 1) {
            throw new IllegalArgumentException("retryAttempt must be at least 1");
        }
        double computedMillis = initialDelay.toMillis() * Math.pow(multiplier, retryAttempt - 1);
        double cappedMillis = Math.min(computedMillis, (double) maxDelay.toMillis());
        return Duration.ofMillis(Math.round(cappedMillis));
    }

    public Duration initialDelay() {
        return initialDelay;
    }

    public double multiplier() {
        return multiplier;
    }

    public Duration maxDelay() {
        return maxDelay;
    }
}
