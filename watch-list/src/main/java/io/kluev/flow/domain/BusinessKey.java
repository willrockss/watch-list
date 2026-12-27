package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-003: validated business key.
 * <p>
 * Non-null and non-blank.
 */
public record BusinessKey(String value) {

    public BusinessKey {
        Objects.requireNonNull(value, "Business key must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Business key must not be blank");
        }
    }
}
