package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-008: validated error message.
 * <p>
 * Non-null and non-blank. Used for retry diagnostics and failure history.
 */
public record ErrorMessage(String value) {

    public ErrorMessage {
        Objects.requireNonNull(value, "Error message must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Error message must not be blank");
        }
    }
}
