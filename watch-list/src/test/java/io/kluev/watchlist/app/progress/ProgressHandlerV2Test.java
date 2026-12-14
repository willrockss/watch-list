package io.kluev.watchlist.app.progress;

import io.kluev.watchlist.app.LockService;
import io.kluev.watchlist.app.SeriesRepository;
import io.kluev.watchlist.app.VideoType;
import io.kluev.watchlist.app.progress.workflow.MarkWatchedWorkflow;
import io.kluev.watchlist.domain.MovieRepository;
import io.kluev.watchlist.domain.Series;
import io.kluev.watchlist.domain.WatchDateStrategy;
import io.kluev.watchlist.infra.config.props.ProgressProperties;
import io.nflow.engine.internal.workflow.ObjectStringMapper;
import io.nflow.engine.workflow.instance.WorkflowInstance;
import io.nflow.engine.service.WorkflowInstanceService;
import io.nflow.engine.workflow.instance.WorkflowInstanceFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.locks.Lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProgressHandlerV2Test {

    @Mock
    private MovieRepository movieRepository;
    @Mock
    private WatchDateStrategy watchDateStrategy;
    @Mock
    private Clock clock;
    @Mock
    private LockService lockService;
    @Mock
    private SeriesRepository seriesRepository;
    @Mock
    private NodeRedNotifier nodeRedNotifier;
    @Mock
    private WorkflowInstanceService workflowInstanceService;
    @Mock
    private WorkflowInstanceFactory workflowInstanceFactory;

    private final WorkflowInstanceFactory realWorkflowInstanceFactory = new WorkflowInstanceFactory(
            new ObjectStringMapper(JsonMapper::new));

    private final Map<VideoType, VideoItemWatchedSpecification> specs = specsMap();

    private static Map<VideoType, VideoItemWatchedSpecification> specsMap() {
        var m = new java.util.HashMap<VideoType, VideoItemWatchedSpecification>();
        m.put(VideoType.EPISODE, new VideoItemWatchedSpecification() {
            @Override
            public VideoType getVideoType() {
                return VideoType.EPISODE;
            }

            @Override
            public boolean isWatched(double progress) {
                return progress >= 98.0;
            }
        });
        m.put(null, new VideoItemWatchedSpecification() {
            @Override
            public VideoType getVideoType() {
                return null;
            }

            @Override
            public boolean isWatched(double progress) {
                return progress > 99.0;
            }
        });
        return m;
    }

    private ProgressHandlerV2 handler(boolean nflowEnabled) {
        lenient().when(workflowInstanceFactory.newWorkflowInstanceBuilder()).thenAnswer(_ -> realWorkflowInstanceFactory.newWorkflowInstanceBuilder());
        var props = new ProgressProperties(nflowEnabled);
        return new ProgressHandlerV2(movieRepository, watchDateStrategy, clock, props,
                workflowInstanceService, workflowInstanceFactory, nodeRedNotifier, lockService, seriesRepository, specs);
    }

    private static ProgressRequestV2 episodeRequest(float progress, Boolean sendNotification) {
        return new ProgressRequestV2(VideoType.EPISODE, "series-1", "/videos/series-1/ep1.mkv", progress, sendNotification);
    }

    private static Lock aLock() {
        return org.mockito.Mockito.mock(Lock.class);
    }

    @Nested
    @DisplayName("Legacy path (toggle off) — byte-for-byte regression")
    class Legacy {

        private ProgressHandlerV2 sut;

        @BeforeEach
        void setUp() {
            sut = handler(false);
        }

        @Test
        void thresholdNotReached() {
            var resp = sut.handle(episodeRequest(50.0f, null));
            assertThat(resp.error()).isNull();
            assertThat(resp.isMarkedAsWatched()).isNull();
            verify(lockService, never()).acquireLock(any());
            verify(workflowInstanceService, never()).listWorkflowInstances(any());
        }

        @Test
        void episodeFound_success() {
            var series = org.mockito.Mockito.mock(Series.class);
            when(seriesRepository.findInProgressById("series-1")).thenReturn(java.util.Optional.of(series));
            when(series.markEpisodeWatched("/videos/series-1/ep1.mkv")).thenReturn(true);
            when(lockService.acquireLock("series-1")).thenReturn(aLock());
            when(nodeRedNotifier.sendNotification("/videos/series-1/ep1.mkv")).thenReturn(null);

            var resp = sut.handle(episodeRequest(100.0f, null));

            assertThat(resp.error()).isNull();
            assertThat(resp.isMarkedAsWatched()).isTrue();
            verify(seriesRepository).save(series);
            verify(nodeRedNotifier).sendNotification("/videos/series-1/ep1.mkv");
        }

        @Test
        void episodeNotFound() {
            when(seriesRepository.findInProgressById("series-1")).thenReturn(java.util.Optional.empty());
            when(lockService.acquireLock("series-1")).thenReturn(aLock());

            var resp = sut.handle(episodeRequest(100.0f, null));

            assertThat(resp.error()).contains("Cannot find series");
            verify(nodeRedNotifier, never()).sendNotification(any());
        }

        @Test
        @DisplayName("EPISODE markEpisodeWatched false → error")
        void episodeMarkWatchedFalse() {
            var series = org.mockito.Mockito.mock(Series.class);
            when(seriesRepository.findInProgressById("series-1")).thenReturn(java.util.Optional.of(series));
            when(series.markEpisodeWatched("/videos/series-1/ep1.mkv")).thenReturn(false);
            when(lockService.acquireLock("series-1")).thenReturn(aLock());

            var resp = sut.handle(episodeRequest(100.0f, null));

            assertThat(resp.error()).contains("Cannot find episode");
            verify(seriesRepository, never()).save(series);
        }

        @Test
        void notificationFails_episodeStillSaved() {
            var series = org.mockito.Mockito.mock(Series.class);
            when(seriesRepository.findInProgressById("series-1")).thenReturn(java.util.Optional.of(series));
            when(series.markEpisodeWatched("/videos/series-1/ep1.mkv")).thenReturn(true);
            when(nodeRedNotifier.sendNotification("/videos/series-1/ep1.mkv")).thenReturn("Unable to send notification due to boom");
            when(lockService.acquireLock("series-1")).thenReturn(aLock());

            var resp = sut.handle(episodeRequest(100.0f, null));

            assertThat(resp.error()).contains("Unable to send notification");
            verify(seriesRepository).save(series);
        }

        @Test
        void sendNotificationFalse_noNotification() {
            var series = org.mockito.Mockito.mock(Series.class);
            when(seriesRepository.findInProgressById("series-1")).thenReturn(java.util.Optional.of(series));
            when(series.markEpisodeWatched("/videos/series-1/ep1.mkv")).thenReturn(true);
            when(lockService.acquireLock("series-1")).thenReturn(aLock());

            var resp = sut.handle(episodeRequest(100.0f, false));

            assertThat(resp.error()).isNull();
            assertThat(resp.isMarkedAsWatched()).isTrue();
            verify(nodeRedNotifier, never()).sendNotification(any());
        }

        @Test
        void lockUnavailable_inProgressError() {
            when(lockService.acquireLock("series-1")).thenReturn(null);

            var resp = sut.handle(episodeRequest(100.0f, null));

            assertThat(resp.error()).isEqualTo("Episode update already in progress");
            verify(seriesRepository, never()).findInProgressById(any());
        }

        @Test
        void movieMarkWatched_success() {
            when(lockService.acquireLock("movie-1")).thenReturn(aLock());
            when(watchDateStrategy.calculateWatchDate(clock)).thenReturn(LocalDate.of(2026, 12, 13));

            var resp = sut.handle(new ProgressRequestV2(VideoType.MOVIE, "movie-1", "/videos/movie.mkv", 100.0f, null));

            assertThat(resp.error()).isNull();
            assertThat(resp.isMarkedAsWatched()).isTrue();
            verify(nodeRedNotifier).sendNotification("/videos/movie.mkv");
        }

        @Test
        void movieMarkWatched_throws() {
            doThrow(new RuntimeException("boom")).when(movieRepository).markWatched(any(), any());
            when(lockService.acquireLock("movie-1")).thenReturn(aLock());

            var resp = sut.handle(new ProgressRequestV2(VideoType.MOVIE, "movie-1", "/videos/movie.mkv", 100.0f, null));

            assertThat(resp.error()).contains("Unable to mark movie");
            verify(nodeRedNotifier, never()).sendNotification(any());
        }
    }

    @Nested
    @DisplayName("nflow path (toggle on): no manual dedup — nflow enforces externalId uniqueness, insert returns existing id")
    class Nflow {

        private ProgressHandlerV2 sut;

        @BeforeEach
        void setUp() {
            sut = handler(true);
            lenient().when(lockService.acquireLock(any())).thenReturn(aLock());
        }

        @Test
        @DisplayName("toggle on: threshold not reached → ok(), insert not called (no process created)")
        void thresholdNotReached_noInstance() {
            var resp = sut.handle(episodeRequest(50.0f, null));
            assertThat(resp.error()).isNull();
            assertThat(resp.isMarkedAsWatched()).isNull();
            assertThat(resp.workflowId()).isNull();
            verify(workflowInstanceService, never()).insertWorkflowInstance(any());
        }

        @Test
        void noExisting_insertsInstance_returnsWorkflowId() {
            when(workflowInstanceService.insertWorkflowInstance(any())).thenReturn(42L);

            var resp = sut.handle(episodeRequest(100.0f, true));

            assertThat(resp.error()).isNull();
            assertThat(resp.isMarkedAsWatched()).isNull();
            assertThat(resp.workflowId()).isEqualTo("42");

            var captor = ArgumentCaptor.forClass(WorkflowInstance.class);
            verify(workflowInstanceService).insertWorkflowInstance(captor.capture());
            var inserted = captor.getValue();
            assertThat(inserted.type).isEqualTo(MarkWatchedWorkflow.TYPE);
            assertThat(inserted.externalId).startsWith("markWatched:series-1:");
            assertThat(inserted.stateVariables.get(MarkWatchedWorkflow.VAR_VIDEO_TYPE)).isEqualTo("EPISODE");
            assertThat(inserted.stateVariables.get(MarkWatchedWorkflow.VAR_VIDEO_ID)).isEqualTo("series-1");
            assertThat(inserted.stateVariables.get(MarkWatchedWorkflow.VAR_VIDEO_PATH)).isEqualTo("/videos/series-1/ep1.mkv");
            assertThat(inserted.stateVariables.get(MarkWatchedWorkflow.VAR_SEND_NOTIFICATION)).isEqualTo("true");
        }

        @Test
        void duplicateRequest_returnsSameWorkflowId_noError() {
            when(workflowInstanceService.insertWorkflowInstance(any())).thenReturn(42L);

            var first = sut.handle(episodeRequest(100.0f, null));
            var second = sut.handle(episodeRequest(100.0f, null));

            assertThat(first.error()).isNull();
            assertThat(second.error()).isNull();
            assertThat(first.workflowId()).isEqualTo("42");
            assertThat(second.workflowId()).isEqualTo("42");
            verify(workflowInstanceService, times(2)).insertWorkflowInstance(any());
        }

        @Test
        @DisplayName("nflow: MOVIE externalId without path hash; sendNotification=false flows into vars")
        void movieExternalId_noPathHash() {
            when(workflowInstanceService.insertWorkflowInstance(any())).thenReturn(7L);

            sut.handle(new ProgressRequestV2(VideoType.MOVIE, "movie-1", "/videos/movie.mkv", 100.0f, false));

            var captor = ArgumentCaptor.forClass(WorkflowInstance.class);
            verify(workflowInstanceService).insertWorkflowInstance(captor.capture());
            assertThat(captor.getValue().externalId).isEqualTo("markWatched:movie-1");
            assertThat(captor.getValue().stateVariables.get(MarkWatchedWorkflow.VAR_SEND_NOTIFICATION)).isEqualTo("false");
        }

        @Test
        void differentEpisodes_differentInstance() {
            when(workflowInstanceService.insertWorkflowInstance(any())).thenReturn(1L);

            sut.handle(episodeRequest(100.0f, null));
            sut.handle(new ProgressRequestV2(VideoType.EPISODE, "series-1", "/videos/series-1/ep2.mkv", 100.0f, null));

            verify(workflowInstanceService, times(2)).insertWorkflowInstance(any());
        }

        @Test
        @DisplayName("duplicate MOVIE request → accepted, same workflowId")
        void duplicateMovie_returnsAcceptedWorkflowId() {
            when(workflowInstanceService.insertWorkflowInstance(any())).thenReturn(7L);

            var first = sut.handle(new ProgressRequestV2(VideoType.MOVIE, "movie-1", "/videos/movie.mkv", 100.0f, false));
            var second = sut.handle(new ProgressRequestV2(VideoType.MOVIE, "movie-1", "/videos/movie.mkv", 100.0f, false));

            assertThat(first.error()).isNull();
            assertThat(second.error()).isNull();
            assertThat(first.workflowId()).isEqualTo("7");
            assertThat(second.workflowId()).isEqualTo("7");
        }
    }
}