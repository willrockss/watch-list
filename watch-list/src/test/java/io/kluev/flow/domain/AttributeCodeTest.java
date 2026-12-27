package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttributeCodeTest {

    @Test
    void accepts_valid_code() {
        assertThat(new AttributeCode("USER_ID").value()).isEqualTo("USER_ID");
    }

    @Test
    void rejects_null() {
        assertThatThrownBy(() -> new AttributeCode(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejects_blank() {
        assertThatThrownBy(() -> new AttributeCode("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AttributeCode("  ")).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "FOUND_MOVIE_ID", "chat_id"})
    void accepts_various_valid_values(String value) {
        assertThat(new AttributeCode(value).value()).isEqualTo(value);
    }
}
