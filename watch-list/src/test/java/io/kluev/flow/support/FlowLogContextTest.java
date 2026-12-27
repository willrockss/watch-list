package io.kluev.flow.support;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;

class FlowLogContextTest {

    @Test
    void sets_and_reads_all_four_structured_logging_keys() {
        FlowLogContext.set("flow-1", "MARK_AS_WATCHED", "3", "worker-7");

        assertThat(FlowLogContext.get(FlowLogContext.FLOW_ID)).hasValue("flow-1");
        assertThat(FlowLogContext.get(FlowLogContext.FLOW_TYPE)).hasValue("MARK_AS_WATCHED");
        assertThat(FlowLogContext.get(FlowLogContext.BUCKET_ID)).hasValue("3");
        assertThat(FlowLogContext.get(FlowLogContext.WORKER_ID)).hasValue("worker-7");
        assertThat(MDC.get(FlowLogContext.FLOW_ID)).isEqualTo("flow-1");
    }

    @Test
    void null_values_are_ignored_not_stored_as_null() {
        FlowLogContext.set("flow-2", null, null, "worker-1");

        assertThat(FlowLogContext.get(FlowLogContext.FLOW_ID)).hasValue("flow-2");
        assertThat(FlowLogContext.get(FlowLogContext.FLOW_TYPE)).isEmpty();
        assertThat(FlowLogContext.get(FlowLogContext.BUCKET_ID)).isEmpty();
        assertThat(FlowLogContext.get(FlowLogContext.WORKER_ID)).hasValue("worker-1");
    }

    @Test
    void clear_removes_all_flow_engine_keys() {
        FlowLogContext.set("flow-3", "SEARCH_MOVIE", "0", "worker-2");
        FlowLogContext.clear();

        assertThat(FlowLogContext.get(FlowLogContext.FLOW_ID)).isEmpty();
        assertThat(FlowLogContext.get(FlowLogContext.FLOW_TYPE)).isEmpty();
        assertThat(FlowLogContext.get(FlowLogContext.BUCKET_ID)).isEmpty();
        assertThat(FlowLogContext.get(FlowLogContext.WORKER_ID)).isEmpty();
    }
}
