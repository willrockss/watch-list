package io.kluev.flow.domain;

/**
 * DOM-007: validated fencing token.
 * <p>
 * Non-negative long. Incremented on every bucket claim; protects lease
 * renewal/release and result persistence against stale workers.
 */
public record FencingToken(long value) {

    public static final long MIN_VALUE = 0;

    public FencingToken {
        if (value < MIN_VALUE) {
            throw new IllegalArgumentException("Fencing token must not be negative");
        }
    }
}
