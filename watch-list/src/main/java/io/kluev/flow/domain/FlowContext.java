package io.kluev.flow.domain;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * API-007..API-011: per-execution context of a single Flow Instance.
 * <p>
 * The context belongs to one execution of one Step: it is created by the Runner
 * from a fresh {@link FlowInstance} snapshot and the latest attributes, and is
 * never stored in a Flow singleton field (API-007). The input attribute map is
 * copied on construction, so mutations of the caller's map do not affect the
 * context.
 * <p>
 * Attribute access is fully typed — there are no implicit conversions
 * (API-009), and mutation is only possible through the typed {@code put}
 * overloads (API-010). {@link #attributes()} returns an immutable snapshot
 * (API-011).
 */
public class FlowContext {

    private final FlowInstance instance;
    private final Map<AttributeCode, AttributeValue> attributes;

    public FlowContext(
        FlowInstance instance,
        Map<AttributeCode, AttributeValue> attributes
    ) {
        this.instance = Objects.requireNonNull(instance, "FlowInstance must not be null");
        Map<AttributeCode, AttributeValue> copy = new HashMap<>();
        for (Map.Entry<AttributeCode, AttributeValue> entry : Objects.requireNonNull(attributes, "attributes map must not be null").entrySet()) {
            Objects.requireNonNull(entry.getKey(), "AttributeCode key must not be null");
            Objects.requireNonNull(entry.getValue(), "AttributeValue must not be null");
            copy.put(entry.getKey(), entry.getValue());
        }
        this.attributes = copy;
    }

    public FlowId flowId() {
        return instance.id();
    }

    public FlowType flowType() {
        return instance.flowType();
    }

    public StepName currentStep() {
        return instance.currentStep();
    }

    public BusinessKey businessKey() {
        return instance.businessKey();
    }

    public StepAttemptCount stepAttemptCount() {
        return instance.stepAttemptCount();
    }

    public Optional<StepName> lastFailedStep() {
        return instance.lastFailedStep();
    }

    public Optional<ErrorMessage> lastError() {
        return instance.lastError();
    }

    public Optional<Instant> lastErrorAt() {
        return instance.lastErrorAt();
    }

    /** API-008: typed getter; empty when the attribute is missing or not a {@code StringAttr}. */
    public Optional<StringAttr> getStringAttr(AttributeCode code) {
        return typed(code, StringAttr.class);
    }

    /** API-008: typed getter; empty when the attribute is missing or not an {@code IntegerAttr}. */
    public Optional<IntegerAttr> getIntegerAttr(AttributeCode code) {
        return typed(code, IntegerAttr.class);
    }

    /** API-008: typed getter; empty when the attribute is missing or not a {@code DecimalAttr}. */
    public Optional<DecimalAttr> getDecimalAttr(AttributeCode code) {
        return typed(code, DecimalAttr.class);
    }

    /** API-008: typed getter; empty when the attribute is missing or not a {@code JsonAttr}. */
    public Optional<JsonAttr> getJsonAttr(AttributeCode code) {
        return typed(code, JsonAttr.class);
    }

    private <T extends AttributeValue> Optional<T> typed(AttributeCode code, Class<T> type) {
        Objects.requireNonNull(code, "AttributeCode must not be null");
        AttributeValue value = attributes.get(code);
        if (type.isInstance(value)) {
            return Optional.of(type.cast(value));
        }
        return Optional.empty();
    }

    /** API-010: typed put only; no {@code put(AttributeCode, Object)} is exposed. */
    public void put(AttributeCode code, StringAttr value) {
        attributes.put(requireNonNull(code), requireNonNull(value));
    }

    /** API-010: typed put only; no {@code put(AttributeCode, Object)} is exposed. */
    public void put(AttributeCode code, IntegerAttr value) {
        attributes.put(requireNonNull(code), requireNonNull(value));
    }

    /** API-010: typed put only; no {@code put(AttributeCode, Object)} is exposed. */
    public void put(AttributeCode code, DecimalAttr value) {
        attributes.put(requireNonNull(code), requireNonNull(value));
    }

    /** API-010: typed put only; no {@code put(AttributeCode, Object)} is exposed. */
    public void put(AttributeCode code, JsonAttr value) {
        attributes.put(requireNonNull(code), requireNonNull(value));
    }

    private <T> T requireNonNull(T value) {
        Objects.requireNonNull(value, "attribute value must not be null");
        return value;
    }

    private AttributeCode requireNonNull(AttributeCode code) {
        Objects.requireNonNull(code, "AttributeCode must not be null");
        return code;
    }

    /** API-011: immutable snapshot of the current attributes. */
    public Map<AttributeCode, AttributeValue> attributes() {
        return Map.copyOf(attributes);
    }
}
