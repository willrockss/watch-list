package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-011: integer attribute value.
 * <p>
 * Null values are rejected.
 */
public record IntegerAttr(Integer value) implements AttributeValue {

    public IntegerAttr {
        Objects.requireNonNull(value, "Integer attribute must not be null");
    }
}
