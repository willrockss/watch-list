package io.kluev.flow.domain;

/**
 * DOM-002: validated flow instance identifier.
 * <p>
 * Positive long values only.
 */
public record FlowId(long value) {

    public FlowId {
        if (value <= 0) {
            throw new IllegalArgumentException("Flow id must be positive");
        }
    }
}
