package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-006: validated worker identifier.
 * <p>
 * Non-null and non-blank. Length constraint aligned with the {@code bucket_lock.locked_by}
 * {@code VARCHAR(100)} column.
 */
public record WorkerId(String value) {

    public static final int MAX_LENGTH = 100;

    public WorkerId {
        Objects.requireNonNull(value, "Worker id must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Worker id must not be blank");
        }
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Worker id must not exceed " + MAX_LENGTH + " characters");
        }
    }
}
