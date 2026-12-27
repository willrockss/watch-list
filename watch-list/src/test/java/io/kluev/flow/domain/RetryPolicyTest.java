package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetryPolicyTest {

    private static final Duration INITIAL = Duration.ofSeconds(5);
    private static final Duration MAX = Duration.ofMinutes(5);

    // API-004: valid construction and accessors.

    @Test
    void accepts_valid_policy_and_exposes_parameters() {
        RetryPolicy policy = new RetryPolicy(5, INITIAL, 2.0, MAX);

        assertThat(policy.maxAttempts()).isEqualTo(5);
        assertThat(policy.initialDelay()).isEqualTo(INITIAL);
        assertThat(policy.multiplier()).isEqualTo(2.0);
        assertThat(policy.maxDelay()).isEqualTo(MAX);
    }

    @Test
    void max_attempts_boundary_one_is_accepted() {
        assertThat(new RetryPolicy(1, INITIAL, 1.0, MAX).maxAttempts()).isEqualTo(1);
    }

    @Test
    void multiplier_one_yields_constant_backoff() {
        RetryPolicy policy = new RetryPolicy(3, INITIAL, 1.0, MAX);
        BackoffCalculator backoff = policy.backoff();

        assertThat(backoff.delayFor(1)).isEqualTo(INITIAL);
        assertThat(backoff.delayFor(2)).isEqualTo(INITIAL);
        assertThat(backoff.delayFor(10)).isEqualTo(INITIAL);
    }

    @Test
    void backoff_calculator_matches_policy_parameters() {
        RetryPolicy policy = new RetryPolicy(4, INITIAL, 2.0, MAX);
        BackoffCalculator backoff = policy.backoff();

        assertThat(backoff.initialDelay()).isEqualTo(policy.initialDelay());
        assertThat(backoff.multiplier()).isEqualTo(policy.multiplier());
        assertThat(backoff.maxDelay()).isEqualTo(policy.maxDelay());
    }

    // API-004: invalid values.

    @Test
    void rejects_max_attempts_below_one() {
        assertThatThrownBy(() -> new RetryPolicy(0, INITIAL, 1.0, MAX))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> new RetryPolicy(-3, INITIAL, 1.0, MAX))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_null_initial_delay() {
        assertThatThrownBy(() -> new RetryPolicy(3, null, 1.0, MAX))
                .isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, -100})
    void rejects_non_positive_initial_delay(long millis) {
        assertThatThrownBy(() -> new RetryPolicy(3, Duration.ofMillis(millis), 1.0, MAX))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_nan_and_infinite_multiplier() {
        assertThatThrownBy(() -> new RetryPolicy(3, INITIAL, Double.NaN, MAX))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("multiplier");
        assertThatThrownBy(() -> new RetryPolicy(3, INITIAL, Double.POSITIVE_INFINITY, MAX))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_multiplier_below_one() {
        assertThatThrownBy(() -> new RetryPolicy(3, INITIAL, 0.5, MAX))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("multiplier");
        assertThatThrownBy(() -> new RetryPolicy(3, INITIAL, -1.0, MAX))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_null_max_delay() {
        assertThatThrownBy(() -> new RetryPolicy(3, INITIAL, 1.0, null))
                .isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void rejects_non_positive_max_delay(long millis) {
        assertThatThrownBy(() -> new RetryPolicy(3, INITIAL, 1.0, Duration.ofMillis(millis)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_max_delay_shorter_than_initial_delay() {
        assertThatThrownBy(() -> new RetryPolicy(3, Duration.ofSeconds(10), 2.0, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxDelay");
    }

    @Test
    void max_delay_equal_to_initial_delay_is_accepted() {
        RetryPolicy policy = new RetryPolicy(3, INITIAL, 2.0, INITIAL);
        assertThat(policy.backoff().delayFor(1)).isEqualTo(INITIAL);
    }
}
