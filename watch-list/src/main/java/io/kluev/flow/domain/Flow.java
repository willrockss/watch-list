package io.kluev.flow.domain;

/**
 * RUN-001: abstract Flow API.
 * <p>
 * A Flow is a stateless Spring bean registered under exactly one
 * {@link FlowType} (RUN-002). The type is the sole implementation identifier —
 * there is no {@code version()} (DOM-017). One {@link RetryPolicy} is shared by
 * all Steps of the Flow (RETRY-010); delay calculation and attempt counting are
 * owned by the Runner and {@link BackoffCalculator}, never by the Flow
 * implementation (API-006).
 */
public abstract class Flow {

    /** The unique Flow type that identifies this implementation in the registry. */
    public abstract FlowType type();

    /** The Flow-level retry policy applied to every Step of this Flow. */
    public abstract RetryPolicy retryPolicy();

    /** Execute one Step for the instance carried by {@code context}. Never returns {@code null}. */
    public abstract StepResult execute(FlowContext context);
}
