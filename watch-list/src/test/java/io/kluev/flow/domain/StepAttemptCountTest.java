package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StepAttemptCountTest {

    @Test
    void accepts_zero() {
        assertThat(new StepAttemptCount(0).value()).isEqualTo(0);
    }

    @Test
    void accepts_positive() {
        assertThat(new StepAttemptCount(5).value()).isEqualTo(5);
    }

    @Test
    void rejects_negative() {
        assertThatThrownBy(() -> new StepAttemptCount(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StepAttemptCount(Integer.MIN_VALUE)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 100, Integer.MAX_VALUE})
    void accepts_non_negative(int value) {
        assertThat(new StepAttemptCount(value).value()).isEqualTo(value);
    }
}
