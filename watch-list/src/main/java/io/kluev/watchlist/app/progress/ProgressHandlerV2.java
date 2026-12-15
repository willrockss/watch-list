package io.kluev.watchlist.app.progress;

import io.kluev.watchlist.app.LockService;
import io.kluev.watchlist.app.SeriesRepository;
import io.kluev.watchlist.app.VideoType;
import io.kluev.watchlist.app.progress.workflow.MarkWatchedWorkflow;
import io.kluev.watchlist.domain.MovieRepository;
import io.kluev.watchlist.domain.WatchDateStrategy;
import io.kluev.watchlist.infra.config.props.ProgressProperties;
import io.nflow.engine.service.WorkflowInstanceService;
import io.nflow.engine.workflow.instance.WorkflowInstanceFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.util.Map;

import static org.apache.commons.lang3.BooleanUtils.isFalse;

@Slf4j
@RequiredArgsConstructor
public class ProgressHandlerV2 {

    private final MovieRepository movieRepository;
    private final WatchDateStrategy watchDateStrategy;
    private final Clock clock;

    private final ProgressProperties progressProperties;
    private final WorkflowInstanceService workflowInstanceService;
    private final WorkflowInstanceFactory workflowInstanceFactory;
    private final NodeRedNotifier nodeRedNotifier;

    private final LockService lockService;
    private final SeriesRepository seriesRepository;

    private final Map<VideoType, VideoItemWatchedSpecification> watchedSpecs;

    public ProgressResponse handle(ProgressRequestV2 request) {
        log.debug("Going to handle progress update {}", request);

        var watchedSpec = getWatchedSpecification(request);
        if (!watchedSpec.isWatched(request.progress())) {
            return ProgressResponse.ok();
        }
        var lock = lockService.acquireLock(request.videoId());
        if (lock == null) {
            log.debug("Unable to acquire lock to update progress for {}", request.videoId());
            return ProgressResponse.error("Episode update already in progress");
        }
        try {
            if (progressProperties.useNflow == Boolean.FALSE) {
                return handleLegacy(request, lock);
            }
            return handleNflow(request);
        } finally {
            lock.unlock();
        }
    }

    private ProgressResponse handleLegacy(ProgressRequestV2 request, Object lock) {
        String error = switch (request.videoType()) {
            case VideoType.EPISODE -> updateWatchedEpisode(request);
            case VideoType.MOVIE -> updateWatchedMovie(request);
        };

        if (error != null) {
            return ProgressResponse.error(error);
        }

        // Send notification until explicitly set to false
        if (!isFalse(request.sendNotification())) {
            error = nodeRedNotifier.sendNotification(request.videoPath());
            if (error != null) {
                return ProgressResponse.error(error);
            }
        }
        log.info("Video {} should be marked as watched. Used lock: {}", request.videoId(), lock);
        return ProgressResponse.watched();
    }

    private ProgressResponse handleNflow(ProgressRequestV2 request) {
        // nflow enforces externalId uniqueness at the DB level: insertWorkflowInstance does not
        // throw for an existing externalId — it silently returns the id of the already existing
        // instance. So there is no manual "check-before-insert" here: just create (or get the
        // existing) process and return its id as "accepted". A client retrying the same request
        // gets back the same workflowId, and no duplicate process is created.
        String externalId = externalIdFor(request);

        var sendNotification = request.sendNotification() == null || request.sendNotification();
        var instance = workflowInstanceFactory.newWorkflowInstanceBuilder()
                .setType(MarkWatchedWorkflow.TYPE)
                .setExternalId(externalId)
                .putStateVariable(MarkWatchedWorkflow.VAR_VIDEO_TYPE, request.videoType().name())
                .putStateVariable(MarkWatchedWorkflow.VAR_VIDEO_ID, request.videoId())
                .putStateVariable(MarkWatchedWorkflow.VAR_VIDEO_PATH, request.videoPath() == null ? "" : request.videoPath())
                .putStateVariable(MarkWatchedWorkflow.VAR_SEND_NOTIFICATION, sendNotification)
                .build();
        long workflowId = workflowInstanceService.insertWorkflowInstance(instance);
        log.info("Video {} accepted for mark-watched via nflow workflow {}", request.videoId(), workflowId);
        return new ProgressResponse(null, true, String.valueOf(workflowId));
    }

    private static String externalIdFor(ProgressRequestV2 request) {
        return switch (request.videoType()) {
            case VideoType.MOVIE -> "markWatched:" + request.videoId();
            case VideoType.EPISODE -> "markWatched:" + request.videoId() + ":" + Integer.toHexString(request.videoPath().hashCode());
        };
    }

    private VideoItemWatchedSpecification getWatchedSpecification(ProgressRequestV2 req) {
        var type = req.videoType();
        var byTypeSpec = watchedSpecs.get(type);
        if (byTypeSpec != null) {
            return byTypeSpec;
        }
        var defaultSpec = watchedSpecs.get(null);
        if (defaultSpec != null) {
            return defaultSpec;
        }
        throw new RuntimeException("Unable to find neither specific nor default specification for " + type);
    }

    private String updateWatchedEpisode(ProgressRequestV2 request) {
        var series = seriesRepository.findInProgressById(request.videoId()).orElse(null);
        if (series == null) {
            return "Cannot find series by %s to mark episode as watched".formatted(request.videoId());
        }

        var isSuccess = series.markEpisodeWatched(request.videoPath());
        if (!isSuccess) {
            return "Cannot find episode to mark as watched or it's already marked as watched";
        }
        seriesRepository.save(series);
        return null;
    }

    private String updateWatchedMovie(ProgressRequestV2 request) {
        try {
            movieRepository.markWatched(request.videoId(), watchDateStrategy.calculateWatchDate(clock));
            return null;
        } catch (Exception e) {
            return "Unable to mark movie %s as watched due to %s".formatted(request.videoId(), e);
        }
    }
}