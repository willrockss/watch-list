---
name: nflow-workflow
description: Skill to create or edit workflow using nFlow library
---
# nFlow Workflow Generator

## Overview

This skill helps create new workflow definitions for the **nFlow** workflow orchestration engine. nFlow is a persistent finite-state machine / microservices orchestrator where workflows are defined **as Java code** (not XML/YAML).

**GitHub:** https://github.com/NitorCreations/nflow

## Quick Reference

### State Types & Handler Signatures

| State Type | Behavior | Handler Return Type |
|------------|----------|---------------------|
| `start` | Initial state | `NextAction` |
| `normal` | Regular processing | `NextAction` |
| `wait` | Waits for external events (child workflows, signals) | `NextAction` |
| `end` | Final state — workflow stops | `void` |
| `manual` | Requires manual intervention | `void` |

### NextAction API (static imports)

```java
import static io.nflow.engine.workflow.definition.NextAction.*;

moveToState(targetState, reason)           // immediate transition
moveToStateAfter(targetState, DateTime, reason)  // delayed transition
retryAfter(DateTime, reason)               // retry current state
stopInState(finalState, reason)            // stop without executing handler
```

### Core Classes

| Class | Package | Source |
|-------|---------|--------|
| `WorkflowDefinition` | `io.nflow.engine.workflow.definition` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/WorkflowDefinition.java) |
| `State` | `io.nflow.engine.workflow.curated` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/curated/State.java) |
| `NextAction` | `io.nflow.engine.workflow.definition` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/NextAction.java) |
| `StateExecution` | `io.nflow.engine.workflow.definition` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/StateExecution.java) |
| `WorkflowSettings` | `io.nflow.engine.workflow.definition` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/WorkflowSettings.java) |
| `WorkflowStateType` | `io.nflow.engine.workflow.definition` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/WorkflowStateType.java) |
| `@StateVar` | `io.nflow.engine.workflow.definition` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/StateVar.java) |
| `@NonRetryable` | `io.nflow.engine.workflow.definition` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/NonRetryable.java) |
| `WorkflowState` | `io.nflow.engine.workflow.definition` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/WorkflowState.java) |

## Workflow Generation

### Template: Basic Workflow

```java
package ${package};

import static io.nflow.engine.workflow.definition.NextAction.moveToState;
import static io.nflow.engine.workflow.definition.NextAction.moveToStateAfter;
import static org.joda.time.DateTime.now;

import io.nflow.engine.workflow.curated.State;
import io.nflow.engine.workflow.definition.NextAction;
import io.nflow.engine.workflow.definition.StateExecution;
import io.nflow.engine.workflow.definition.WorkflowDefinition;
import io.nflow.engine.workflow.definition.WorkflowStateType;

public class ${ClassName}Workflow extends WorkflowDefinition {

    public static final String TYPE = "${type}";
${stateVars}    private static final State ${INITIAL_STATE_NAME} = new State("${initialState}", WorkflowStateType.start, "${initialStateDescription}");
    private static final State ERROR = new State("error", WorkflowStateType.manual, "Error state");

    public ${ClassName}Workflow() {
        super(TYPE, ${INITIAL_STATE_NAME}, ERROR);
        setDescription("${description}");
${transitions}    }

${stateHandlers}
}
```

### Template: Workflow with Settings

```java
public ${ClassName}Workflow() {
    super(TYPE, ${INITIAL_STATE_NAME}, ERROR,
        new WorkflowSettings.Builder()
            .setMaxRetries(${maxRetries})
            .setMinErrorTransitionDelay(${minDelay})
            .setMaxErrorTransitionDelay(${maxDelay})
            .setHistoryDeletableAfter(org.joda.time.Period.days(${historyDays}))
            .setDefaultPriority((short) ${priority})
            .build());
    permit(${INITIAL_STATE_NAME}, ${FIRST_NORMAL_STATE});
}
```

### Template: Child Workflow Pattern

```java
public NextAction process(StateExecution execution) {
    // Create child workflows
    execution.addChildWorkflows(
        ChildWorkflow.TYPE,
        Map.of("childData", "value")
    );
    // Wait for children
    return NextAction.moveToState(WAIT_FOR_CHILDREN, "Created children");
}

public NextAction waitForChildrenToFinish(StateExecution execution) {
    if (execution.hasUnfinishedChildWorkflows()) {
        return NextAction.retryAfter(now().plusSeconds(5), "Waiting for children");
    }
    return moveToState(DONE, "All children finished");
}
```

### Template: Signal-Based Pattern

```java
public NextAction waitSignal(StateExecution execution) {
    execution.setSignal(1, "Waiting for signal");
    return NextAction.moveToState(WAIT_SIGNAL, "Signaled");
}

public NextAction handleSignal(StateExecution execution) {
    Integer signal = execution.getSignal();
    // process signal
    return moveToState(DONE, "Signal processed: " + signal);
}
```

## Registration in Spring Boot

### Register workflow as a bean

```java
@Bean
public ${ClassName}Workflow ${className}Workflow() {
    return new ${ClassName}Workflow();
}
```

### Create workflow instances

```java
@Inject private WorkflowInstanceService workflowInstances;
@Inject private WorkflowInstanceFactory workflowInstanceFactory;

workflowInstances.insertWorkflowInstance(
    workflowInstanceFactory.newWorkflowInstanceBuilder()
        .setType(${ClassName}Workflow.TYPE)
        .setExternalId("unique-key")
        .putStateVariable(${ClassName}Workflow.VAR_SOMETHING, initialValue)
        .build()
);
```

### Import configuration

```java
@SpringBootApplication
@Import({EngineConfiguration.class, RestConfiguration.class})
public class Application { /* ... */ }
```

## Common Patterns

### Pattern 1: Simple loop with delay
```java
permit(REPEAT, REPEAT);
// Handler: return moveToStateAfter(REPEAT, now().plusSeconds(10), "Next");
```

### Pattern 2: Linear with error handling
```java
permit(START, PROCESS);
permit(PROCESS, FINISH);
// Failure: permit(PROCESS, FINISH, ERROR);
```

### Pattern 3: Split-merge (bulk processing)
```java
permit(SPLIT, WAIT_FOR_CHILDREN);
permit(WAIT_FOR_CHILDREN, MERGE);
permit(MERGE, DONE);
```

### Pattern 4: State variable management
```java
// Read/write via StateExecution
int count = execution.getVariable(COUNTER, Integer.class);
execution.setVariable(COUNTER, count + 1);

// Or inject via @StateVar
public NextAction myState(StateExecution execution,
    @StateVar(value = "counter", readOnly = true) int counter) {
    // counter is auto-populated
}
```

## Important Rules

1. **Every non-final state MUST have a handler method** returning `NextAction`
2. **Every final state (`end`, `manual`) MUST return `void`**
3. **Handler method name MUST match state name** exactly (verified at startup)
4. **TYPE constant must be unique** across all workflow definitions
5. **State constants must be `public static`** or registered via `registerState()`
6. Use `@StateVar` for injecting state variables into handler parameters
7. Use `@NonRetryable` on exception classes to skip retry and go directly to error state
8. Workflow settings are configured via `WorkflowSettings.Builder` passed to `super()`

## Dependencies

### nflow-engine (core only)
```xml
<dependency>
    <groupId>io.nflow</groupId>
    <artifactId>nflow-engine</artifactId>
    <version>11.1.0</version>
</dependency>
```

### nflow-rest-api-spring-web (REST API + Explorer UI)
```xml
<dependency>
    <groupId>io.nflow</groupId>
    <artifactId>nflow-rest-api-spring-web</artifactId>
    <version>11.1.0</version>
</dependency>
```

## Reference Examples

### Example Workflows (nflow-examples)

| Example | Local Path | GitHub |
|---------|-----------|--------|
| Simple workflow (Gradle) | `nflow-examples/spring-boot/full-stack/gradle/.../ExampleWorkflow.java` | [Link](https://github.com/NitorCreations/nflow/blob/master/nflow-examples/spring-boot/full-stack/gradle/src/main/java/io/nflow/springboot/fullstack/gradle/ExampleWorkflow.java) |
| Simple workflow (Maven) | `nflow-examples/spring-boot/full-stack/maven/.../ExampleWorkflow.java` | [Link](https://github.com/NitorCreations/nflow/blob/master/nflow-examples/spring-boot/full-stack/maven/src/main/java/io/nflow/springboot/fullstack/maven/ExampleWorkflow.java) |
| Child workflow | `nflow-examples/spring-boot/full-stack/gradle/.../ChildWorkflow.java` | [Link](https://github.com/NitorCreations/nflow/blob/master/nflow-examples/spring-boot/full-stack/gradle/src/main/java/io/nflow/springboot/fullstack/gradle/ChildWorkflow.java) |
| App config (full-stack) | `nflow-examples/spring-boot/full-stack/gradle/.../DemoApplication.java` | [Link](https://github.com/NitorCreations/nflow/blob/master/nflow-examples/spring-boot/full-stack/gradle/src/main/java/io/nflow/springboot/fullstack/gradle/DemoApplication.java) |
| App config (bare-minimum) | `nflow-examples/spring-boot/bare-minimum/gradle/.../DemoApplication.java` | [Link](https://github.com/NitorCreations/nflow/blob/master/nflow-examples/spring-boot/bare-minimum/gradle/src/main/java/io/nflow/springboot/bareminimum/gradle/DemoApplication.java) |
| Custom config | `nflow-examples/spring-boot/full-stack/gradle/.../CustomConfig.java` | [Link](https://github.com/NitorCreations/nflow/blob/master/nflow-examples/spring-boot/full-stack/gradle/src/main/java/io/nflow/springboot/fullstack/gradle/CustomConfig.java) |
| Web config | `nflow-examples/spring-boot/full-stack/gradle/.../WebConfig.java` | [Link](https://github.com/NitorCreations/nflow/blob/master/nflow-examples/spring-boot/full-stack/gradle/src/main/java/io/nflow/springboot/fullstack/gradle/WebConfig.java) |

### Curated Workflows (nflow-engine)

| Workflow | Local Path | GitHub |
|----------|-----------|--------|
| `State` helper | `nflow-engine/.../curated/State.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/curated/State.java) |
| `CronWorkflow` | `nflow-engine/.../curated/CronWorkflow.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/curated/CronWorkflow.java) |
| `BulkWorkflow` | `nflow-engine/.../curated/BulkWorkflow.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/curated/BulkWorkflow.java) |
| `MaintenanceWorkflow` | `nflow-engine/.../curated/MaintenanceWorkflow.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/curated/MaintenanceWorkflow.java) |

### Core Definition Classes (nflow-engine)

| Class | Local Path | GitHub |
|-------|-----------|--------|
| `WorkflowDefinition` | `nflow-engine/.../definition/WorkflowDefinition.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/WorkflowDefinition.java) |
| `WorkflowSettings` | `nflow-engine/.../definition/WorkflowSettings.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/WorkflowSettings.java) |
| `NextAction` | `nflow-engine/.../definition/NextAction.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/NextAction.java) |
| `StateExecution` | `nflow-engine/.../definition/StateExecution.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/StateExecution.java) |
| `WorkflowStateType` | `nflow-engine/.../definition/WorkflowStateType.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/WorkflowStateType.java) |
| `StateVar` | `nflow-engine/.../definition/StateVar.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/StateVar.java) |
| `NonRetryable` | `nflow-engine/.../definition/NonRetryable.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/workflow/definition/NonRetryable.java) |

### Configuration Classes

| Class | Local Path | GitHub |
|-------|-----------|--------|
| `EngineConfiguration` | `nflow-engine/.../config/EngineConfiguration.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/config/EngineConfiguration.java) |
| `NFlow` qualifier | `nflow-engine/.../config/NFlow.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/config/NFlow.java) |
| `PropertiesConfiguration` | `nflow-engine/.../config/PropertiesConfiguration.java` | [Source](https://github.com/NitorCreations/nflow/blob/master/nflow-engine/src/main/java/io/nflow/engine/config/PropertiesConfiguration.java) |

### REST API Configuration

| Class | Module | GitHub |
|-------|--------|--------|
| `RestConfiguration` | `nflow-rest-api-spring-web` | [Browse](https://github.com/NitorCreations/nflow/tree/master/nflow-rest-api-spring-web/src/main/java/io/nflow/rest) |

### Database Schemas

| Database | Local Path | GitHub |
|----------|-----------|--------|
| All DDL | `nflow-engine/src/main/resources/scripts/db/*.create.ddl.sql` | [Browse](https://github.com/NitorCreations/nflow/tree/master/nflow-engine/src/main/resources/scripts/db) |
