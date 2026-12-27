package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BusinessKeyTest {

    @Test
    void accepts_valid_business_key() {
        assertThat(new BusinessKey("user:42:movie:7").value()).isEqualTo("user:42:movie:7");
    }

    @Test
    void rejects_null() {
        assertThatThrownBy(() -> new BusinessKey(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejects_blank() {
        assertThatThrownBy(() -> new BusinessKey("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BusinessKey("   ")).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "order-123", "some:tenant:key"})
    void accepts_various_valid_values(String value) {
        assertThat(new BusinessKey(value).value()).isEqualTo(value);
    }
}
