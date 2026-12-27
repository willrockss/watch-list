package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-003: validated attribute code.
 * <p>
 * Non-null and non-blank.
 */
public record AttributeCode(String value) {

    public AttributeCode {
        Objects.requireNonNull(value, "Attribute code must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Attribute code must not be blank");
        }
    }
}
