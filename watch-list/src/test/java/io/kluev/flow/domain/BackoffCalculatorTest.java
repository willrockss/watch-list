package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BackoffCalculatorTest {

    // API-005: first delay, growth, cap.

    @Test
    void first_delay_equals_initial_delay() {
        BackoffCalculator backoff = new BackoffCalculator(Duration.ofSeconds(5), 2.0, Duration.ofMinutes(5));

        assertThat(backoff.delayFor(1)).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void delay_grows_by_multiplier_each_attempt() {
        BackoffCalculator backoff = new BackoffCalculator(Duration.ofMillis(1000), 3.0, Duration.ofHours(1));

        assertThat(backoff.delayFor(1)).isEqualTo(Duration.ofMillis(1000));
        assertThat(backoff.delayFor(2)).isEqualTo(Duration.ofMillis(3000));
        assertThat(backoff.delayFor(3)).isEqualTo(Duration.ofMillis(9000));
        assertThat(backoff.delayFor(4)).isEqualTo(Duration.ofMillis(27000));
    }

    @Test
    void delay_is_capped_at_max_delay() {
        BackoffCalculator backoff = new BackoffCalculator(Duration.ofSeconds(1), 2.0, Duration.ofSeconds(5));

        assertThat(backoff.delayFor(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(backoff.delayFor(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(backoff.delayFor(3)).isEqualTo(Duration.ofSeconds(4));
        assertThat(backoff.delayFor(4)).isEqualTo(Duration.ofSeconds(5)); // 8s capped to 5s
        assertThat(backoff.delayFor(100)).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void constant_multiplier_yields_constant_delay() {
        BackoffCalculator backoff = new BackoffCalculator(Duration.ofSeconds(7), 1.0, Duration.ofSeconds(7));

        assertThat(backoff.delayFor(1)).isEqualTo(Duration.ofSeconds(7));
        assertThat(backoff.delayFor(50)).isEqualTo(Duration.ofSeconds(7));
    }

    @Test
    void overflow_is_capped_not_spilled() {
        BackoffCalculator backoff = new BackoffCalculator(Duration.ofMillis(1), 10.0, Duration.ofSeconds(10));

        assertThat(backoff.delayFor(100)).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void caps_at_max_even_when_initial_equals_max() {
        BackoffCalculator backoff = new BackoffCalculator(Duration.ofSeconds(5), 2.0, Duration.ofSeconds(5));

        assertThat(backoff.delayFor(1)).isEqualTo(Duration.ofSeconds(5));
        assertThat(backoff.delayFor(2)).isEqualTo(Duration.ofSeconds(5));
    }

    // Validation shared with RetryPolicy.

    @Test
    void rejects_non_positive_initial_delay() {
        assertThatThrownBy(() -> new BackoffCalculator(Duration.ZERO, 1.0, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_multiplier_below_one() {
        assertThatThrownBy(() -> new BackoffCalculator(Duration.ofSeconds(1), 0.9, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_max_delay_shorter_than_initial_delay() {
        assertThatThrownBy(() -> new BackoffCalculator(Duration.ofSeconds(10), 2.0, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // Attempt numbering.

    @Test
    void rejects_retry_attempt_below_one() {
        BackoffCalculator backoff = new BackoffCalculator(Duration.ofSeconds(1), 2.0, Duration.ofSeconds(10));

        assertThatThrownBy(() -> backoff.delayFor(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> backoff.delayFor(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 10, 1000})
    void accepts_positive_attempts(int attempt) {
        assertThat(new BackoffCalculator(Duration.ofMillis(100), 1.5, Duration.ofMinutes(1)).delayFor(attempt))
                .isPositive();
    }
}
