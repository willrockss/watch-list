package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlowIdTest {

    @Test
    void accepts_positive_one() {
        assertThat(new FlowId(1).value()).isEqualTo(1);
    }

    @Test
    void accepts_large_positive() {
        assertThat(new FlowId(Long.MAX_VALUE).value()).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void rejects_zero() {
        assertThatThrownBy(() -> new FlowId(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_negative() {
        assertThatThrownBy(() -> new FlowId(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FlowId(Long.MIN_VALUE)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 16, 1000, Long.MAX_VALUE})
    void accepts_positive_values(long value) {
        assertThat(new FlowId(value).value()).isEqualTo(value);
    }
}
