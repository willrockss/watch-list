package io.kluev.flow.domain;

import tools.jackson.databind.JsonNode;

import java.util.Objects;

/**
 * DOM-011: JSON attribute value backed by Jackson 3 {@code JsonNode}.
 * <p>
 * Null values (SQL NULL) are rejected. A JSON null node ({@code NullNode}) is
 * a valid non-null value and is distinct from SQL NULL (DOM-013).
 */
public record JsonAttr(JsonNode value) implements AttributeValue {

    public JsonAttr {
        Objects.requireNonNull(value, "JSON attribute must not be null");
    }
}
