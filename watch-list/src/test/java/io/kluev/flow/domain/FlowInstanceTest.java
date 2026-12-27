package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlowInstanceTest {

    private static final FlowId ID = new FlowId(1);
    private static final FlowType TYPE = new FlowType("MARK_AS_WATCHED");
    private static final StepName STEP = new StepName("MARK_WATCHED");
    private static final BusinessKey KEY = new BusinessKey("user:42:movie:7");
    private static final VirtualBucketId BUCKET = VirtualBucketId.fromBusinessKey(KEY);
    private static final FlowStatus STATUS = FlowStatus.READY;
    private static final StepAttemptCount ATTEMPTS = new StepAttemptCount(0);
    private static final OptimisticLockVersion VERSION = new OptimisticLockVersion(0);

    @Test
    void constructs_with_all_fields_and_diagnostic_optionals_empty() {
        FlowInstance instance = new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION);

        assertThat(instance.id()).isEqualTo(ID);
        assertThat(instance.flowType()).isEqualTo(TYPE);
        assertThat(instance.currentStep()).isEqualTo(STEP);
        assertThat(instance.businessKey()).isEqualTo(KEY);
        assertThat(instance.virtualBucketId()).isEqualTo(BUCKET);
        assertThat(instance.status()).isEqualTo(STATUS);
        assertThat(instance.stepAttemptCount()).isEqualTo(ATTEMPTS);
        assertThat(instance.lastFailedStep()).isEmpty();
        assertThat(instance.lastError()).isEmpty();
        assertThat(instance.lastErrorAt()).isEmpty();
        assertThat(instance.version()).isEqualTo(VERSION);
    }

    @Test
    void carries_diagnostic_fields_when_present() {
        StepName failedStep = new StepName("SEND_NOTIFICATION");
        ErrorMessage error = new ErrorMessage("boom");
        Instant at = Instant.EPOCH;
        FlowInstance instance = new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, FlowStatus.FAILED, ATTEMPTS,
                Optional.of(failedStep), Optional.of(error), Optional.of(at), VERSION);

        assertThat(instance.lastFailedStep()).hasValue(failedStep);
        assertThat(instance.lastError()).hasValue(error);
        assertThat(instance.lastErrorAt()).hasValue(at);
    }

    @Test
    void virtual_bucket_matches_business_key_bucket_calculation() {
        FlowInstance instance = new FlowInstance(ID, TYPE, STEP, KEY,
                VirtualBucketId.fromBusinessKey(KEY), STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION);
        assertThat(instance.virtualBucketId().value())
                .isEqualTo(Math.floorMod(KEY.value().hashCode(), 16));
    }

    @Test
    void rejects_null_required_fields() {
        assertThatThrownBy(() -> new FlowInstance(null, TYPE, STEP, KEY, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, null, STEP, KEY, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, null, KEY, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, STEP, null, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, STEP, KEY, null, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, null, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, STATUS, null,
                Optional.empty(), Optional.empty(), Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejects_null_diagnostic_optionals_preserving_semantics() {
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, STATUS, ATTEMPTS,
                null, Optional.empty(), Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), null, Optional.empty(), VERSION))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), null, VERSION))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void version_field_is_optimistic_lock_counter_not_flow_impl_version() {
        // DOM-017: version is only the DB optimistic-lock counter.
        FlowInstance instance = new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, STATUS, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), new OptimisticLockVersion(7));
        assertThat(instance.version()).isInstanceOf(OptimisticLockVersion.class);
        assertThat(instance.version().value()).isEqualTo(7);
    }
}
