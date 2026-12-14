package io.kluev.watchlist.app.progress.workflow;

import io.nflow.engine.workflow.definition.WorkflowState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class MarkWatchedWorkflowDefinitionTest {

    @Test
    void forwardTransitionsAndStatesAreRegistered() {
        // deps are only used inside state methods, not in the constructor, so nulls are fine for definion introspection
        var wf = new MarkWatchedWorkflow(null, null, null, null, null);

        Set<String> stateNames = wf.getStates().stream().map(WorkflowState::name).collect(Collectors.toSet());
        assertThat(stateNames).containsExactlyInAnyOrder("start", "markWatched", "sendNotification", "watched", "error");

        assertThat(wf.getAllowedTransitions())
                .containsEntry("start", List.of("markWatched"))
                .containsEntry("markWatched", List.of("sendNotification", "watched"))
                .containsEntry("sendNotification", List.of("watched"));
    }
}