package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StepResultTest {

    private static final StepName NEXT_STEP = new StepName("SEND_NOTIFICATION");
    private static final Instant AT = Instant.parse("2030-01-01T00:00:00Z");
    private static final ErrorMessage ERROR = new ErrorMessage("temporary failure");

    // API-001: the closed action set.

    @Test
    void action_enum_contains_exactly_the_five_specified_values() {
        assertThat(StepResult.Action.values())
                .containsExactly(StepResult.Action.NEXT, StepResult.Action.COMPLETE,
                        StepResult.Action.WAIT, StepResult.Action.RETRY, StepResult.Action.FAIL);
    }

    // API-003: factories and the values of every field.

    @Test
    void next_sets_action_and_next_step_only() {
        StepResult result = StepResult.next(NEXT_STEP);

        assertThat(result.action()).isEqualTo(StepResult.Action.NEXT);
        assertThat(result.nextStep()).isEqualTo(NEXT_STEP);
        assertThat(result.nextExecutionAt()).isNull();
        assertThat(result.error()).isNull();
    }

    @Test
    void complete_has_no_extra_fields() {
        StepResult result = StepResult.complete();

        assertThat(result.action()).isEqualTo(StepResult.Action.COMPLETE);
        assertThat(result.nextStep()).isNull();
        assertThat(result.nextExecutionAt()).isNull();
        assertThat(result.error()).isNull();
    }

    @Test
    void wait_until_sets_action_and_next_execution_at_only() {
        StepResult result = StepResult.waitUntil(AT);

        assertThat(result.action()).isEqualTo(StepResult.Action.WAIT);
        assertThat(result.nextStep()).isNull();
        assertThat(result.nextExecutionAt()).isEqualTo(AT);
        assertThat(result.error()).isNull();
    }

    @Test
    void retry_sets_action_and_error_only() {
        StepResult result = StepResult.retry(ERROR);

        assertThat(result.action()).isEqualTo(StepResult.Action.RETRY);
        assertThat(result.nextStep()).isNull();
        assertThat(result.nextExecutionAt()).isNull();
        assertThat(result.error()).isEqualTo(ERROR);
    }

    @Test
    void fail_sets_action_and_error_only() {
        StepResult result = StepResult.fail(ERROR);

        assertThat(result.action()).isEqualTo(StepResult.Action.FAIL);
        assertThat(result.nextStep()).isNull();
        assertThat(result.nextExecutionAt()).isNull();
        assertThat(result.error()).isEqualTo(ERROR);
    }

    @Test
    void factories_reject_null_arguments() {
        assertThatThrownBy(() -> StepResult.next(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> StepResult.waitUntil(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> StepResult.retry(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> StepResult.fail(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void factory_results_are_equal_when_fields_match() {
        assertThat(StepResult.next(NEXT_STEP)).isEqualTo(StepResult.next(NEXT_STEP));
        assertThat(StepResult.complete()).isEqualTo(StepResult.complete());
        assertThat(StepResult.waitUntil(AT)).isEqualTo(StepResult.waitUntil(AT));
        assertThat(StepResult.retry(ERROR)).isEqualTo(StepResult.retry(ERROR));
        assertThat(StepResult.fail(ERROR)).isEqualTo(StepResult.fail(ERROR));
    }

    // API-002: required-field validation and non-applicable fields must be null.

    @Test
    void next_requires_next_step() {
        assertThatThrownBy(() -> new StepResult(StepResult.Action.NEXT, null, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("NEXT requires nextStep");
    }

    @Test
    void next_rejects_non_applicable_fields() {
        assertThatThrownBy(() -> new StepResult(StepResult.Action.NEXT, NEXT_STEP, AT, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NEXT must not set nextExecutionAt");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.NEXT, NEXT_STEP, null, ERROR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NEXT must not set error");
    }

    @Test
    void complete_rejects_any_extra_field() {
        assertThatThrownBy(() -> new StepResult(StepResult.Action.COMPLETE, NEXT_STEP, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("COMPLETE must not set nextStep");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.COMPLETE, null, AT, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("COMPLETE must not set nextExecutionAt");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.COMPLETE, null, null, ERROR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("COMPLETE must not set error");
    }

    @Test
    void wait_requires_next_execution_at_and_rejects_non_applicable_fields() {
        assertThatThrownBy(() -> new StepResult(StepResult.Action.WAIT, null, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("WAIT requires nextExecutionAt");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.WAIT, NEXT_STEP, AT, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("WAIT must not set nextStep");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.WAIT, null, AT, ERROR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("WAIT must not set error");
    }

    @Test
    void retry_requires_error_and_rejects_non_applicable_fields() {
        assertThatThrownBy(() -> new StepResult(StepResult.Action.RETRY, null, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("RETRY requires error");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.RETRY, NEXT_STEP, null, ERROR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RETRY must not set nextStep");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.RETRY, null, AT, ERROR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RETRY must not set nextExecutionAt");
    }

    @Test
    void fail_requires_error_and_rejects_non_applicable_fields() {
        assertThatThrownBy(() -> new StepResult(StepResult.Action.FAIL, null, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("FAIL requires error");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.FAIL, NEXT_STEP, null, ERROR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("FAIL must not set nextStep");
        assertThatThrownBy(() -> new StepResult(StepResult.Action.FAIL, null, AT, ERROR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("FAIL must not set nextExecutionAt");
    }

    @Test
    void null_action_is_rejected() {
        assertThatThrownBy(() -> new StepResult(null, null, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("Action must not be null");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"NEXT", "COMPLETE", "WAIT", "RETRY", "FAIL"})
    void every_action_is_representable_in_canonical_constructor(String actionName) {
        StepResult.Action action = actionName == null ? null : StepResult.Action.valueOf(actionName);
        // the canonical constructor accepts exactly the five actions when fields are valid;
        // null action is rejected above, so this loop documents the valid set.
        if (action != null) {
            StepResult result = switch (action) {
                case NEXT -> new StepResult(action, NEXT_STEP, null, null);
                case COMPLETE -> new StepResult(action, null, null, null);
                case WAIT -> new StepResult(action, null, AT, null);
                case RETRY, FAIL -> new StepResult(action, null, null, ERROR);
            };
            assertThat(result.action()).isEqualTo(action);
        }
    }
}
