package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-001: validated flow type identifier.
 * <p>
 * Non-null, non-blank, maximum length 100.
 */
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
