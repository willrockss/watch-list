package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlowStatusTest {

    @Test
    void has_exactly_the_five_specified_values() {
        assertThat(FlowStatus.values()).containsExactly(
                FlowStatus.READY, FlowStatus.RUNNING, FlowStatus.COMPLETED, FlowStatus.FAILED, FlowStatus.CANCELLED);
    }

    @Test
    void ready_is_present() {
        assertThat(FlowStatus.valueOf("READY")).isEqualTo(FlowStatus.READY);
    }

    @Test
    void waiting_is_not_a_flow_status() {
        assertThatThrownBy(() -> FlowStatus.valueOf("WAITING"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void all_values_are_distinct() {
        assertThat(FlowStatus.values()).hasSize(5);
    }
}
