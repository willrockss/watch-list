package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-003: validated step name.
 * <p>
 * Non-null and non-blank.
 */
public record StepName(String value) {

    public StepName {
        Objects.requireNonNull(value, "Step name must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Step name must not be blank");
        }
    }
}
