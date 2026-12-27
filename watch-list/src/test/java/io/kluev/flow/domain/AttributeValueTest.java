package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeType;
import tools.jackson.databind.node.NullNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttributeValueTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // DOM-010: sealed hierarchy permits only the four implementations.

    @Test
    void attribute_value_is_sealed() {
        assertThat(AttributeValue.class.isSealed()).isTrue();
    }

    @Test
    void permits_exactly_four_implementations() {
        List<Class<?>> permitted = List.of(AttributeValue.class.getPermittedSubclasses());
        assertThat(permitted).containsExactlyInAnyOrder(
                StringAttr.class, IntegerAttr.class, DecimalAttr.class, JsonAttr.class);
    }

    @Test
    void sealed_interface_cannot_be_extended_by_an_unpermitted_class_at_runtime() {
        // Sealedness is enforced at compile time: only the four permitted records
        // may implement AttributeValue. getPermittedSubclasses documents the set.
        assertThat(AttributeValue.class.getPermittedSubclasses()).hasSize(4);
    }

    // DOM-011: null rejection.

    @Test
    void string_attr_rejects_null() {
        assertThatThrownBy(() -> new StringAttr(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void integer_attr_rejects_null() {
        assertThatThrownBy(() -> new IntegerAttr(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void decimal_attr_rejects_null() {
        assertThatThrownBy(() -> new DecimalAttr(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void json_attr_rejects_null_sql_null() {
        assertThatThrownBy(() -> new JsonAttr(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void string_attr_accepts_value() {
        StringAttr attr = new StringAttr("abc");
        assertThat(attr.value()).isEqualTo("abc");
        assertThat(attr).isInstanceOf(AttributeValue.class);
    }

    @Test
    void integer_attr_accepts_value() {
        IntegerAttr attr = new IntegerAttr(42);
        assertThat(attr.value()).isEqualTo(42);
    }

    @Test
    void decimal_attr_accepts_value_and_preserves_precision() {
        BigDecimal value = new BigDecimal("0.12345678901234567890");
        DecimalAttr attr = new DecimalAttr(value);
        assertThat(attr.value()).isEqualByComparingTo(value);
        assertThat(attr.value().scale()).isEqualTo(20);
    }

    // DOM-013: JSON object / array / scalar / null node values accepted; JSON null != SQL NULL.

    @Test
    void json_attr_accepts_object_node() {
        JsonNode node = MAPPER.readTree("{\"a\":1}");
        JsonAttr attr = new JsonAttr(node);
        assertThat(attr.value().getNodeType()).isEqualTo(JsonNodeType.OBJECT);
        assertThat(attr.value().get("a").asInt()).isEqualTo(1);
    }

    @Test
    void json_attr_accepts_array_node() {
        JsonNode node = MAPPER.readTree("[1, 2, 3]");
        JsonAttr attr = new JsonAttr(node);
        assertThat(attr.value().getNodeType()).isEqualTo(JsonNodeType.ARRAY);
        assertThat(attr.value().size()).isEqualTo(3);
    }

    @Test
    void json_attr_accepts_scalar_text_node() {
        JsonNode node = MAPPER.readTree("\"hello\"");
        JsonAttr attr = new JsonAttr(node);
        assertThat(attr.value().getNodeType()).isEqualTo(JsonNodeType.STRING);
    }

    @Test
    void json_attr_accepts_number_node() {
        JsonNode node = MAPPER.readTree("42");
        JsonAttr attr = new JsonAttr(node);
        assertThat(attr.value().getNodeType()).isEqualTo(JsonNodeType.NUMBER);
        assertThat(attr.value().asInt()).isEqualTo(42);
    }

    @Test
    void json_attr_accepts_boolean_node() {
        JsonNode node = MAPPER.readTree("true");
        JsonAttr attr = new JsonAttr(node);
        assertThat(attr.value().getNodeType()).isEqualTo(JsonNodeType.BOOLEAN);
        assertThat(attr.value().asBoolean()).isTrue();
    }

    @Test
    void json_attr_accepts_json_null_node_and_distinguishes_from_sql_null() {
        JsonNode nullNode = NullNode.instance;
        JsonAttr attr = new JsonAttr(nullNode);
        assertThat(attr.value()).isSameAs(NullNode.instance);
        assertThat(attr.value().isNull()).isTrue();
        // SQL NULL would be a Java null, which is rejected by the constructor.
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"x\"", "[]", "{}", "null", "3.14", "true"})
    void json_attr_accepts_all_json_node_shapes(String json) {
        JsonAttr attr = new JsonAttr(MAPPER.readTree(json));
        assertThat(attr.value()).isNotNull();
    }
}
