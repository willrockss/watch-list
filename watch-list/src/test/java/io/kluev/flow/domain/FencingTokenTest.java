package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FencingTokenTest {

    @Test
    void accepts_zero() {
        assertThat(new FencingToken(0).value()).isEqualTo(0);
    }

    @Test
    void accepts_positive() {
        assertThat(new FencingToken(1).value()).isEqualTo(1);
        assertThat(new FencingToken(Long.MAX_VALUE).value()).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void rejects_negative() {
        assertThatThrownBy(() -> new FencingToken(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FencingToken(Long.MIN_VALUE)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1, 2, 100, Long.MAX_VALUE})
    void accepts_non_negative(long value) {
        assertThat(new FencingToken(value).value()).isEqualTo(value);
    }
}
