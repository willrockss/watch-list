package io.kluev.flow.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * DOM-014: flow instance state, expressed entirely through value objects.
 * <p>
 * Nullable diagnostic fields ({@code lastFailedStep}, {@code lastError},
 * {@code lastErrorAt}) are modelled with {@link Optional}. The {@code version}
 * field is exclusively the DB optimistic-lock counter (DOM-017), not a Flow
 * implementation version.
 */
public record FlowInstance(
    FlowId id,
    FlowType flowType,
    StepName currentStep,
    BusinessKey businessKey,
    VirtualBucketId virtualBucketId,
    FlowStatus status,
    StepAttemptCount stepAttemptCount,
    Optional<StepName> lastFailedStep,
    Optional<ErrorMessage> lastError,
    Optional<Instant> lastErrorAt,
    OptimisticLockVersion version
) {

    public FlowInstance {
        Objects.requireNonNull(id, "Flow id must not be null");
        Objects.requireNonNull(flowType, "Flow type must not be null");
        Objects.requireNonNull(currentStep, "Current step must not be null");
        Objects.requireNonNull(businessKey, "Business key must not be null");
        Objects.requireNonNull(virtualBucketId, "Virtual bucket id must not be null");
        Objects.requireNonNull(status, "Flow status must not be null");
        Objects.requireNonNull(stepAttemptCount, "Step attempt count must not be null");
        Objects.requireNonNull(lastFailedStep, "lastFailedStep must not be null (use Optional.empty)");
        Objects.requireNonNull(lastError, "lastError must not be null (use Optional.empty)");
        Objects.requireNonNull(lastErrorAt, "lastErrorAt must not be null (use Optional.empty)");
        Objects.requireNonNull(version, "Version must not be null");
    }
}
