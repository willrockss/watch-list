package io.kluev.flow.support;

import org.slf4j.MDC;

import java.util.Optional;

/**
 * MDC (mapped diagnostic context) helpers for the Universal Flow Engine.
 * <p>
 * SETUP-005: structured logging carries flow_id, flow_type, bucket_id and
 * worker_id. Values are plain strings here on purpose: the domain value
 * objects (FlowId, FlowType, VirtualBucketId, WorkerId) live in the domain
 * layer and are resolved to strings at the persistence/worker boundary before
 * being passed to this helper.
 */
public final class FlowLogContext {

    public static final String FLOW_ID = "flow_id";
    public static final String FLOW_TYPE = "flow_type";
    public static final String BUCKET_ID = "bucket_id";
    public static final String WORKER_ID = "worker_id";

    private FlowLogContext() {
    }

    public static void set(String flowId, String flowType, String bucketId, String workerId) {
        if (flowId != null) {
            MDC.put(FLOW_ID, flowId);
        }
        if (flowType != null) {
            MDC.put(FLOW_TYPE, flowType);
        }
        if (bucketId != null) {
            MDC.put(BUCKET_ID, bucketId);
        }
        if (workerId != null) {
            MDC.put(WORKER_ID, workerId);
        }
    }

    public static void clear() {
        MDC.remove(FLOW_ID);
        MDC.remove(FLOW_TYPE);
        MDC.remove(BUCKET_ID);
        MDC.remove(WORKER_ID);
    }

    public static Optional<String> get(String key) {
        return Optional.ofNullable(MDC.get(key));
    }
}
