package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkerIdTest {

    @Test
    void accepts_valid_worker_id() {
        assertThat(new WorkerId("worker-7").value()).isEqualTo("worker-7");
    }

    @Test
    void accepts_exactly_100_characters() {
        String value = "w".repeat(100);
        assertThat(new WorkerId(value).value()).hasSize(100);
    }

    @Test
    void rejects_null() {
        assertThatThrownBy(() -> new WorkerId(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejects_blank() {
        assertThatThrownBy(() -> new WorkerId("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkerId("   ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_over_100_characters() {
        assertThatThrownBy(() -> new WorkerId("w".repeat(101)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("100");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "worker-1", "12345"})
    void accepts_various_valid_values(String value) {
        assertThat(new WorkerId(value).value()).isEqualTo(value);
    }
}
