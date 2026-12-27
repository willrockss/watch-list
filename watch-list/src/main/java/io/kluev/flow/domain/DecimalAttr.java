package io.kluev.flow.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * DOM-011: decimal attribute value.
 * <p>
 * Null values are rejected. Full {@code BigDecimal} precision is preserved.
 */
public record DecimalAttr(BigDecimal value) implements AttributeValue {

    public DecimalAttr {
        Objects.requireNonNull(value, "Decimal attribute must not be null");
    }
}
