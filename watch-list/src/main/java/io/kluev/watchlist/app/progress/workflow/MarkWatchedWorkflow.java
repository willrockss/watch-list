package io.kluev.watchlist.app.progress.workflow;

import io.kluev.watchlist.app.SeriesRepository;
import io.kluev.watchlist.app.VideoType;
import io.kluev.watchlist.app.progress.NodeRedNotifier;
import io.kluev.watchlist.domain.MovieRepository;
import io.kluev.watchlist.domain.WatchDateStrategy;
import io.nflow.engine.workflow.curated.State;
import io.nflow.engine.workflow.definition.NextAction;
import io.nflow.engine.workflow.definition.StateExecution;
import io.nflow.engine.workflow.definition.WorkflowDefinition;
import io.nflow.engine.workflow.definition.WorkflowSettings;
import io.nflow.engine.workflow.definition.WorkflowStateType;
import lombok.extern.slf4j.Slf4j;
import org.joda.time.Duration;

import java.time.Clock;
import java.time.LocalDate;

import static io.nflow.engine.workflow.definition.NextAction.moveToState;
import static io.nflow.engine.workflow.definition.NextAction.retryAfter;
import static org.joda.time.DateTime.now;

@Slf4j
public class MarkWatchedWorkflow extends WorkflowDefinition {

    public static final String TYPE = "markWatched";

    public static final String VAR_VIDEO_TYPE = "videoType";
    public static final String VAR_VIDEO_ID = "videoId";
    public static final String VAR_VIDEO_PATH = "videoPath";
    public static final String VAR_SEND_NOTIFICATION = "sendNotification";
    public static final String VAR_WATCH_DATE = "watchDate";
    public static final String VAR_ERROR_MESSAGE = "errorMessage";

    private static final State START = new State("start", WorkflowStateType.start, "Validate request and compute watch date once");
    private static final State MARK_WATCHED = new State("markWatched", WorkflowStateType.normal, "Dispatch EPISODE/MOVIE markWatched + save");
    private static final State SEND_NOTIFICATION = new State("sendNotification", WorkflowStateType.normal, "Send POST notification to Node-RED");
    private static final State WATCHED = new State("watched", WorkflowStateType.end, "Video marked as watched");
    private static final State ERROR = new State("error", WorkflowStateType.manual, "Manual intervention required");

    private final MovieRepository movieRepository;
    private final WatchDateStrategy watchDateStrategy;
    private final Clock clock;
    private final SeriesRepository seriesRepository;
    private final NodeRedNotifier nodeRedNotifier;

    public MarkWatchedWorkflow(
            MovieRepository movieRepository,
            WatchDateStrategy watchDateStrategy,
            Clock clock,
            SeriesRepository seriesRepository,
            NodeRedNotifier nodeRedNotifier
    ) {
        super(TYPE, START, ERROR, new WorkflowSettings.Builder()
                .setMaxRetries(10)
                .setMinErrorTransitionDelay(Duration.millis(1000))
                .setMaxErrorTransitionDelay(Duration.millis(60_000))
                .build());
        permit(START, MARK_WATCHED);
        permit(MARK_WATCHED, SEND_NOTIFICATION);
        permit(MARK_WATCHED, WATCHED);
        permit(SEND_NOTIFICATION, WATCHED);
        this.movieRepository = movieRepository;
        this.watchDateStrategy = watchDateStrategy;
        this.clock = clock;
        this.seriesRepository = seriesRepository;
        this.nodeRedNotifier = nodeRedNotifier;
    }

    public NextAction start(StateExecution execution) {
        var videoTypeStr = execution.getVariable(VAR_VIDEO_TYPE);
        var videoId = execution.getVariable(VAR_VIDEO_ID);
        var videoPath = execution.getVariable(VAR_VIDEO_PATH);
        if (videoTypeStr == null || videoTypeStr.isBlank() || videoId == null || videoId.isBlank()) {
            execution.setVariable(VAR_ERROR_MESSAGE, "videoType and videoId are required");
            return moveToState(ERROR, "invalid start variables");
        }
        VideoType videoType;
        try {
            videoType = VideoType.valueOf(videoTypeStr);
        } catch (IllegalArgumentException e) {
            execution.setVariable(VAR_ERROR_MESSAGE, "Unknown videoType: " + videoTypeStr);
            return moveToState(ERROR, "unknown videoType");
        }
        if (VideoType.EPISODE.equals(videoType) && (videoPath == null || videoPath.isBlank())) {
            execution.setVariable(VAR_ERROR_MESSAGE, "videoPath is required for EPISODE");
            return moveToState(ERROR, "videoPath required for episode");
        }
        if (execution.getVariable(VAR_WATCH_DATE) == null) {
            execution.setVariable(VAR_WATCH_DATE, watchDateStrategy.calculateWatchDate(clock).toString());
        }
        if (execution.getVariable(VAR_SEND_NOTIFICATION) == null) {
            execution.setVariable(VAR_SEND_NOTIFICATION, true);
        }
        return moveToState(MARK_WATCHED, "start validated: " + videoType + " " + videoId);
    }

    public NextAction markWatched(StateExecution execution) {
        VideoType videoType = VideoType.valueOf(execution.getVariable(VAR_VIDEO_TYPE));
        String videoId = execution.getVariable(VAR_VIDEO_ID);
        String videoPath = execution.getVariable(VAR_VIDEO_PATH);
        String error = switch (videoType) {
            case EPISODE -> updateWatchedEpisode(videoId, videoPath);
            case MOVIE -> updateWatchedMovie(videoId, execution);
        };
        if (error != null) {
            execution.setVariable(VAR_ERROR_MESSAGE, error);
            return moveToState(ERROR, "markWatched failed: " + error);
        }
        Boolean sendNotification = execution.getVariable(VAR_SEND_NOTIFICATION, Boolean.class);
        if (sendNotification == null || sendNotification) {
            return moveToState(SEND_NOTIFICATION, "notification enabled");
        }
        return moveToState(WATCHED, "notification disabled");
    }

    public NextAction sendNotification(StateExecution execution) {
        String videoPath = execution.getVariable(VAR_VIDEO_PATH);
        String error = nodeRedNotifier.sendNotification(videoPath);
        if (error != null) {
            execution.setVariable(VAR_ERROR_MESSAGE, error);
            return retryAfter(now().plusSeconds(2), "notification send failed: " + error);
        }
        return moveToState(WATCHED, "notification sent");
    }

    public void watched(StateExecution execution) {
        log.info("Video {} marked as watched", execution.getVariable(VAR_VIDEO_ID));
    }

    public void error(StateExecution execution) {
        log.warn("MarkWatchedWorkflow {} finished in error state, message: {}",
                execution.getWorkflowInstanceExternalId(), execution.getVariable(VAR_ERROR_MESSAGE));
    }

    private String updateWatchedEpisode(String videoId, String videoPath) {
        var series = seriesRepository.findInProgressById(videoId).orElse(null);
        if (series == null) {
            return "Cannot find series by %s to mark episode as watched".formatted(videoId);
        }
        var isSuccess = series.markEpisodeWatched(videoPath);
        if (!isSuccess) {
            return "Cannot find episode to mark as watched or it's already marked as watched";
        }
        seriesRepository.save(series);
        return null;
    }

    private String updateWatchedMovie(String videoId, StateExecution execution) {
        try {
            LocalDate watchDate = execution.getVariable(VAR_WATCH_DATE) != null
                    ? LocalDate.parse(execution.getVariable(VAR_WATCH_DATE))
                    : watchDateStrategy.calculateWatchDate(clock);
            movieRepository.markWatched(videoId, watchDate);
            return null;
        } catch (Exception e) {
            return "Unable to mark movie %s as watched due to %s".formatted(videoId, e);
        }
    }
}