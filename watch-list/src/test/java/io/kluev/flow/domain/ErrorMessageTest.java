package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ErrorMessageTest {

    @Test
    void accepts_valid_message() {
        assertThat(new ErrorMessage("timeout").value()).isEqualTo("timeout");
    }

    @Test
    void rejects_null() {
        assertThatThrownBy(() -> new ErrorMessage(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejects_blank() {
        assertThatThrownBy(() -> new ErrorMessage("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ErrorMessage("   ")).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "retry exhausted", "some:error:code"})
    void accepts_various_valid_values(String value) {
        assertThat(new ErrorMessage(value).value()).isEqualTo(value);
    }
}
