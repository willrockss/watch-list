package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StepNameTest {

    @Test
    void accepts_valid_step_name() {
        assertThat(new StepName("MARK_WATCHED").value()).isEqualTo("MARK_WATCHED");
    }

    @Test
    void rejects_null() {
        assertThatThrownBy(() -> new StepName(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejects_blank() {
        assertThatThrownBy(() -> new StepName("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StepName("  ")).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "FIND_ON_KINOPOISK", "step-1"})
    void accepts_various_valid_values(String value) {
        assertThat(new StepName(value).value()).isEqualTo(value);
    }
}
