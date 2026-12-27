package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class FlowTest {

    private static final FlowType TYPE = new FlowType("TEST_FLOW");
    private static final RetryPolicy RETRY_POLICY = new RetryPolicy(3, Duration.ofSeconds(1), 1.0, Duration.ofSeconds(10));

    @Test
    void concrete_flow_implements_the_abstract_api() {
        Flow flow = new Flow() {
            @Override
            public FlowType type() {
                return TYPE;
            }

            @Override
            public RetryPolicy retryPolicy() {
                return RETRY_POLICY;
            }

            @Override
            public StepResult execute(FlowContext context) {
                assertThat(context.currentStep()).isEqualTo(new StepName("DO_WORK"));
                return StepResult.next(new StepName("NEXT_STEP"));
            }
        };

        assertThat(flow.type()).isEqualTo(TYPE);
        assertThat(flow.retryPolicy()).isEqualTo(RETRY_POLICY);

        FlowInstance instance = new FlowInstance(new FlowId(1), TYPE, new StepName("DO_WORK"),
                new BusinessKey("k"), VirtualBucketId.fromBusinessKey(new BusinessKey("k")),
                FlowStatus.READY, new StepAttemptCount(0),
                Optional.empty(), Optional.empty(), Optional.empty(), new OptimisticLockVersion(0));
        // FlowInstance optionals are non-null by construction; use empty diagnostics.
        FlowContext context = new FlowContext(instance, Map.of());
        StepResult result = flow.execute(context);

        assertThat(result.action()).isEqualTo(StepResult.Action.NEXT);
        assertThat(result.nextStep()).isEqualTo(new StepName("NEXT_STEP"));
    }
}
