package io.kluev.flow.domain;

/**
 * DOM-005: validated optimistic-lock version counter.
 * <p>
 * Non-negative values only. This is exclusively the DB optimistic-lock counter
 * and is not a Flow implementation version (DOM-017).
 */
public record OptimisticLockVersion(long value) {

    public OptimisticLockVersion {
        if (value < 0) {
            throw new IllegalArgumentException("Version must not be negative");
        }
    }
}
