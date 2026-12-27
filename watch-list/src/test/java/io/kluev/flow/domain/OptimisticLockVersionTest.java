package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OptimisticLockVersionTest {

    @Test
    void accepts_zero() {
        assertThat(new OptimisticLockVersion(0).value()).isEqualTo(0);
    }

    @Test
    void accepts_positive() {
        assertThat(new OptimisticLockVersion(42).value()).isEqualTo(42);
    }

    @Test
    void rejects_negative() {
        assertThatThrownBy(() -> new OptimisticLockVersion(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OptimisticLockVersion(Long.MIN_VALUE)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1, 2, 999, Long.MAX_VALUE})
    void accepts_non_negative(long value) {
        assertThat(new OptimisticLockVersion(value).value()).isEqualTo(value);
    }
}
