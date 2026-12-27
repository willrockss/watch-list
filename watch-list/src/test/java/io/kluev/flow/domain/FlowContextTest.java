package io.kluev.flow.domain;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.NullNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlowContextTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final FlowId ID = new FlowId(1);
    private static final FlowType TYPE = new FlowType("MARK_AS_WATCHED");
    private static final StepName STEP = new StepName("MARK_WATCHED");
    private static final BusinessKey KEY = new BusinessKey("user:42:movie:7");
    private static final StepAttemptCount ATTEMPTS = new StepAttemptCount(3);
    private static final VirtualBucketId BUCKET = VirtualBucketId.fromBusinessKey(KEY);

    private final Map<AttributeCode, AttributeValue> inputAttributes = new HashMap<>();

    private FlowInstance instance;
    private FlowContext context;

    @BeforeEach
    void setUp() {
        instance = new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, FlowStatus.READY, ATTEMPTS,
                Optional.empty(), Optional.empty(), Optional.empty(), new OptimisticLockVersion(0));
        inputAttributes.clear();
        context = new FlowContext(instance, inputAttributes);
    }

    // Instance-derived accessors delegate to the FlowInstance snapshot.

    @Test
    void exposes_flow_instance_identity() {
        assertThat(context.flowId()).isEqualTo(ID);
        assertThat(context.flowType()).isEqualTo(TYPE);
        assertThat(context.currentStep()).isEqualTo(STEP);
        assertThat(context.businessKey()).isEqualTo(KEY);
        assertThat(context.stepAttemptCount()).isEqualTo(ATTEMPTS);
    }

    @Test
    void exposes_diagnostic_optionals_when_empty_and_when_present() {
        assertThat(context.lastFailedStep()).isEmpty();
        assertThat(context.lastError()).isEmpty();
        assertThat(context.lastErrorAt()).isEmpty();

        StepName failedStep = new StepName("SEND_NOTIFICATION");
        ErrorMessage error = new ErrorMessage("boom");
        Instant at = Instant.EPOCH;
        FlowInstance failedInstance = new FlowInstance(ID, TYPE, STEP, KEY, BUCKET, FlowStatus.FAILED, ATTEMPTS,
                Optional.of(failedStep), Optional.of(error), Optional.of(at), new OptimisticLockVersion(1));
        FlowContext failedContext = new FlowContext(failedInstance, Map.of());

        assertThat(failedContext.lastFailedStep()).hasValue(failedStep);
        assertThat(failedContext.lastError()).hasValue(error);
        assertThat(failedContext.lastErrorAt()).hasValue(at);
    }

    // API-008 / API-009: typed getters, missing attributes, wrong-type reads.

    @Test
    void typed_getters_return_present_values() {
        inputAttributes.put(new AttributeCode("USER_ID"), new StringAttr("user:42"));
        inputAttributes.put(new AttributeCode("COUNT"), new IntegerAttr(7));
        inputAttributes.put(new AttributeCode("PRICE"), new DecimalAttr(new BigDecimal("9.99")));
        JsonNode node = MAPPER.readTree("{\"a\":1}");
        inputAttributes.put(new AttributeCode("META"), new JsonAttr(node));
        FlowContext ctx = new FlowContext(instance, inputAttributes);

        assertThat(ctx.getStringAttr(new AttributeCode("USER_ID"))).hasValue(new StringAttr("user:42"));
        assertThat(ctx.getIntegerAttr(new AttributeCode("COUNT"))).hasValue(new IntegerAttr(7));
        assertThat(ctx.getDecimalAttr(new AttributeCode("PRICE"))).hasValue(new DecimalAttr(new BigDecimal("9.99")));
        assertThat(ctx.getJsonAttr(new AttributeCode("META"))).hasValue(new JsonAttr(node));
    }

    @Test
    void typed_getters_return_empty_for_missing_attributes() {
        assertThat(context.getStringAttr(new AttributeCode("MISSING"))).isEmpty();
        assertThat(context.getIntegerAttr(new AttributeCode("MISSING"))).isEmpty();
        assertThat(context.getDecimalAttr(new AttributeCode("MISSING"))).isEmpty();
        assertThat(context.getJsonAttr(new AttributeCode("MISSING"))).isEmpty();
    }

    @Test
    void wrong_type_reads_return_empty_without_implicit_conversion() {
        inputAttributes.put(new AttributeCode("USER_ID"), new StringAttr("user:42"));
        inputAttributes.put(new AttributeCode("COUNT"), new IntegerAttr(7));
        inputAttributes.put(new AttributeCode("PRICE"), new DecimalAttr(new BigDecimal("9.99")));
        inputAttributes.put(new AttributeCode("META"), new JsonAttr(NullNode.instance));
        FlowContext ctx = new FlowContext(instance, inputAttributes);

        assertThat(ctx.getIntegerAttr(new AttributeCode("USER_ID"))).isEmpty();
        assertThat(ctx.getDecimalAttr(new AttributeCode("USER_ID"))).isEmpty();
        assertThat(ctx.getJsonAttr(new AttributeCode("USER_ID"))).isEmpty();

        assertThat(ctx.getStringAttr(new AttributeCode("COUNT"))).isEmpty();
        assertThat(ctx.getDecimalAttr(new AttributeCode("COUNT"))).isEmpty();
        assertThat(ctx.getJsonAttr(new AttributeCode("COUNT"))).isEmpty();

        assertThat(ctx.getStringAttr(new AttributeCode("PRICE"))).isEmpty();
        assertThat(ctx.getIntegerAttr(new AttributeCode("PRICE"))).isEmpty();
        assertThat(ctx.getJsonAttr(new AttributeCode("PRICE"))).isEmpty();

        assertThat(ctx.getStringAttr(new AttributeCode("META"))).isEmpty();
        assertThat(ctx.getIntegerAttr(new AttributeCode("META"))).isEmpty();
        assertThat(ctx.getDecimalAttr(new AttributeCode("META"))).isEmpty();
    }

    // API-010: typed put overloads only.

    @Test
    void typed_put_overwrites_existing_typed_value() {
        AttributeCode code = new AttributeCode("USER_ID");
        context.put(code, new StringAttr("user:42"));
        context.put(code, new StringAttr("user:99"));

        assertThat(context.getStringAttr(code)).hasValue(new StringAttr("user:99"));
    }

    @Test
    void typed_put_stores_each_type_under_its_typed_getter() {
        AttributeCode code = new AttributeCode("X");
        context.put(code, new StringAttr("s"));
        assertThat(context.getStringAttr(code)).hasValue(new StringAttr("s"));

        context.put(code, new IntegerAttr(1));
        assertThat(context.getStringAttr(code)).isEmpty();
        assertThat(context.getIntegerAttr(code)).hasValue(new IntegerAttr(1));

        context.put(code, new DecimalAttr(BigDecimal.ONE));
        assertThat(context.getIntegerAttr(code)).isEmpty();
        assertThat(context.getDecimalAttr(code)).hasValue(new DecimalAttr(BigDecimal.ONE));

        context.put(code, new JsonAttr(NullNode.instance));
        assertThat(context.getDecimalAttr(code)).isEmpty();
        assertThat(context.getJsonAttr(code)).hasValue(new JsonAttr(NullNode.instance));
    }

    @Test
    void put_rejects_null_code_and_null_value() {
        assertThatThrownBy(() -> context.put(null, new StringAttr("x")))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> context.put(new AttributeCode("X"), (StringAttr) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> context.put(new AttributeCode("X"), (IntegerAttr) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> context.put(new AttributeCode("X"), (DecimalAttr) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> context.put(new AttributeCode("X"), (JsonAttr) null))
                .isInstanceOf(NullPointerException.class);
    }

    // API-007: constructor copies the input map; API-011: immutable snapshot.

    @Test
    void context_is_not_affected_by_later_mutations_of_the_input_map() {
        inputAttributes.put(new AttributeCode("USER_ID"), new StringAttr("user:42"));
        FlowContext snapshot = new FlowContext(instance, inputAttributes);

        inputAttributes.put(new AttributeCode("COUNT"), new IntegerAttr(7));
        inputAttributes.remove("USER_ID");

        assertThat(snapshot.getStringAttr(new AttributeCode("USER_ID"))).hasValue(new StringAttr("user:42"));
        assertThat(snapshot.getIntegerAttr(new AttributeCode("COUNT"))).isEmpty();
    }

    @Test
    void attributes_returns_immutable_snapshot() {
        context.put(new AttributeCode("USER_ID"), new StringAttr("user:42"));

        Map<AttributeCode, AttributeValue> snapshot = context.attributes();
        assertThat(snapshot).hasSize(1);
        assertThat(snapshot.get(new AttributeCode("USER_ID"))).isEqualTo(new StringAttr("user:42"));

        assertThatThrownBy(() -> snapshot.put(new AttributeCode("COUNT"), new IntegerAttr(1)))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.remove(new AttributeCode("USER_ID")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void attributes_snapshot_reflects_typed_puts() {
        context.put(new AttributeCode("A"), new StringAttr("a"));
        context.put(new AttributeCode("B"), new IntegerAttr(2));

        Map<AttributeCode, AttributeValue> snapshot = context.attributes();
        assertThat(snapshot).hasSize(2);
        assertThat(snapshot.get(new AttributeCode("A"))).isEqualTo(new StringAttr("a"));
        assertThat(snapshot.get(new AttributeCode("B"))).isEqualTo(new IntegerAttr(2));
    }

    @Test
    void rejects_null_instance_and_null_attribute_map() {
        assertThatThrownBy(() -> new FlowContext(null, Map.of()))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("FlowInstance");
        assertThatThrownBy(() -> new FlowContext(instance, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("attributes map");
    }

    @Test
    void getter_rejects_null_attribute_code() {
        assertThatThrownBy(() -> context.getStringAttr(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> context.getIntegerAttr(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> context.getDecimalAttr(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> context.getJsonAttr(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void input_map_must_not_contain_null_keys_or_values() {
        Map<AttributeCode, AttributeValue> nullKey = new HashMap<>();
        nullKey.put(null, new StringAttr("s"));
        assertThatThrownBy(() -> new FlowContext(instance, nullKey)).isInstanceOf(NullPointerException.class);

        Map<AttributeCode, AttributeValue> nullValue = new HashMap<>();
        nullValue.put(new AttributeCode("X"), null);
        assertThatThrownBy(() -> new FlowContext(instance, nullValue)).isInstanceOf(NullPointerException.class);
    }
}
