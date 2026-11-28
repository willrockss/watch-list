package io.kluev.watchlist.app.searchcontent.temporal;

import io.kluev.watchlist.app.DownloadableContentInfo;
import io.kluev.watchlist.app.chat.CallbackCommand;
import io.kluev.watchlist.app.common.temporal.TemporalQueues;
import io.kluev.watchlist.common.utils.NumberUtils;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Workflow;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.List;

@SuppressWarnings("unused")
@Slf4j
@WorkflowImpl(taskQueues = TemporalQueues.DEFAULT_WORKFLOW_QUEUE)
public class SearchContentWorkflowImpl implements SearchContentWorkflow {

    private final SearchContentActivities activities = Workflow.newActivityStub(
            SearchContentActivities.class,
            ActivityOptions.newBuilder()
                    .setTaskQueue(TemporalQueues.DEFAULT_ACTIVITY_QUEUE)
                    .setStartToCloseTimeout(Duration.ofMinutes(10))
                    .setRetryOptions(
                            RetryOptions.newBuilder()
                                    .setInitialInterval(Duration.ofSeconds(1))
                                    .setBackoffCoefficient(2.0)
                                    .setMaximumAttempts(5)
                                    .build())
                    .build());

    private List<DownloadableContentInfo> found;
    private Integer selectedIndex;
    private CallbackCommand command;

    @Override
    public void run(SearchContentRequest req) {
        var movie = req.toMovieItem();
        found = activities.findDownloadableContent(movie);

        var buttonPrefix = "T|%s|%s|processUserCommand|s_".formatted(
                Workflow.getInfo().getWorkflowType(),
                Workflow.getInfo().getWorkflowId());
        activities.sendSelectContentRequest(buttonPrefix, found);

        Workflow.await(() -> selectedIndex != null);

        var content = found.get(selectedIndex);
        var saved = activities.downloadAndSave(content, movie);
        if (saved.link() != null) {
            activities.sendMessage(
                    command.response().chatId(),
                    "`%s` будет скачан по magnet-ссылке",
                    movie.getTitle());
        } else {
            activities.sendMessage(
                    command.response().chatId(),
                    "`file://%s` был успешно скачан",
                    saved.path().replace("torrent", "tt"));
        }
        activities.publishContentSelected(movie, saved);
    }

    @Override
    public void processUserCommand(CallbackCommand command) {
        String cmd = command.command();
        String indexRaw = cmd.startsWith("s_") ? cmd.substring(2) : cmd;
        Integer parsed = NumberUtils.parseOrNull(indexRaw);
        int selectedIndex = parsed == null ? -1 : parsed - 1;
        if (selectedIndex < 0 || selectedIndex >= found.size()) {
            log.error("Invalid selected index {}. Found count {}. Ignore", selectedIndex, found.size());
            return;
        }
        this.command = command;
        this.selectedIndex = selectedIndex;
    }
}