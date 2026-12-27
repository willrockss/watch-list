package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-011: string attribute value.
 * <p>
 * Null values are rejected.
 */
public record StringAttr(String value) implements AttributeValue {

    public StringAttr {
        Objects.requireNonNull(value, "String attribute must not be null");
    }
}
