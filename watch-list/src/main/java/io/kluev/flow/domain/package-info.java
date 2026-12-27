/**
 * Universal Flow Engine — domain layer (DEV-006).
 * <p>
 * Value objects, enums and domain records (FlowType, FlowId, StepName,
 * BusinessKey, AttributeCode, VirtualBucketId, FlowStatus, AttributeValue
 * hierarchy, FlowInstance, StepResult, RetryPolicy, BackoffCalculator,
 * FlowContext, Flow).
 * <p>
 * No JDBC/Spring types may leak into this package.
 */
package io.kluev.flow.domain;
