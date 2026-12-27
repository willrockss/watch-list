package io.kluev.flow.domain;

/**
 * DOM-010: sealed attribute value hierarchy.
 * <p>
 * Only {@link StringAttr}, {@link IntegerAttr}, {@link DecimalAttr} and
 * {@link JsonAttr} are permitted. The persistence mapper converts between
 * these value objects and the {@code str_value}/{@code integer_value}/
 * {@code decimal_value}/{@code json_value} columns; exactly one column is
 * populated per row.
 */
public sealed interface AttributeValue
    permits StringAttr, IntegerAttr, DecimalAttr, JsonAttr {
}
