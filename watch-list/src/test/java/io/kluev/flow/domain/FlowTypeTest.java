package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlowTypeTest {

    @Test
    void accepts_valid_flow_type() {
        FlowType ft = new FlowType("MARK_AS_WATCHED");
        assertThat(ft.value()).isEqualTo("MARK_AS_WATCHED");
    }

    @Test
    void accepts_exactly_100_characters() {
        String value = "X".repeat(100);
        assertThat(new FlowType(value).value()).hasSize(100);
    }

    @Test
    void rejects_null() {
        assertThatThrownBy(() -> new FlowType(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("must not be null");
    }

    @Test
    void rejects_blank_values() {
        assertThatThrownBy(() -> new FlowType("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FlowType("   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FlowType("\t")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_over_100_characters() {
        assertThatThrownBy(() -> new FlowType("X".repeat(101)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("100");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "SEARCH_MOVIE", "Flow_With_123"})
    void accepts_various_valid_values(String value) {
        assertThat(new FlowType(value).value()).isEqualTo(value);
    }
}
