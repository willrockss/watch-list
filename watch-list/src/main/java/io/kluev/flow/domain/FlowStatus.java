package io.kluev.flow.domain;

/**
 * DOM-009: lifecycle status of a flow instance.
 * <p>
 * Exactly these values: READY, RUNNING, COMPLETED, FAILED, CANCELLED.
 * {@code WAITING} intentionally does not exist here — it is only a history
 * status ({@code flow_step_execution.status}), never an instance status.
 */
public enum FlowStatus {

    READY,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}
