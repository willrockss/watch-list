package io.kluev.watchlist.app.progress.workflow;

import io.kluev.watchlist.app.SeriesRepository;
import io.kluev.watchlist.app.progress.NodeRedNotifier;
import io.kluev.watchlist.domain.MovieRepository;
import io.kluev.watchlist.domain.Series;
import io.kluev.watchlist.domain.WatchDateStrategy;
import io.nflow.engine.workflow.definition.StateExecution;
import io.nflow.engine.workflow.definition.NextAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MarkWatchedWorkflowTest {

    @Mock
    private MovieRepository movieRepository;
    @Mock
    private WatchDateStrategy watchDateStrategy;
    @Mock
    private Clock clock;
    @Mock
    private SeriesRepository seriesRepository;
    @Mock
    private NodeRedNotifier nodeRedNotifier;
    @Mock
    private StateExecution execution;

    private MarkWatchedWorkflow sut;

    @BeforeEach
    void setUp() {
        sut = new MarkWatchedWorkflow(movieRepository, watchDateStrategy, clock, seriesRepository, nodeRedNotifier);
        lenient().when(watchDateStrategy.calculateWatchDate(clock)).thenReturn(LocalDate.of(2026, 12, 13));
    }

    private void givenVars(String videoType, String videoId, String videoPath) {
        when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_TYPE)).thenReturn(videoType);
        when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_ID)).thenReturn(videoId);
        when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_PATH)).thenReturn(videoPath);
    }

    private static void assertState(NextAction action, String expectedStateName) {
        assertThat(action.getNextState().name()).isEqualTo(expectedStateName);
    }

    @Nested
    class Start {

        @Test
        void validEpisode_movesToMarkWatched() {
            givenVars("EPISODE", "series-1", "/videos/series-1/ep1.mkv");

            assertState(sut.start(execution), "markWatched");
            verify(execution).setVariable(eq(MarkWatchedWorkflow.VAR_WATCH_DATE), anyString());
            verify(execution).setVariable(eq(MarkWatchedWorkflow.VAR_SEND_NOTIFICATION), eq(true));
        }

        @Test
        void missingRequired_movesToError() {
            givenVars(null, null, null);

            assertState(sut.start(execution), "error");
            verify(execution).setVariable(eq(MarkWatchedWorkflow.VAR_ERROR_MESSAGE), anyString());
        }

        @Test
        void episodeRequiresPath() {
            givenVars("EPISODE", "series-1", null);

            assertState(sut.start(execution), "error");
        }

        @Test
        void unknownVideoType() {
            givenVars("RADIO", "x", "/p");

            assertState(sut.start(execution), "error");
        }
    }

    @Nested
    @DisplayName("markWatched: EPISODE/MOVIE + save")
    class MarkWatched {

        @Test
        void episodeFound() {
            givenVars("EPISODE", "series-1", "/videos/series-1/ep1.mkv");
            var series = org.mockito.Mockito.mock(Series.class);
            when(seriesRepository.findInProgressById("series-1")).thenReturn(java.util.Optional.of(series));
            when(series.markEpisodeWatched("/videos/series-1/ep1.mkv")).thenReturn(true);

            assertState(sut.markWatched(execution), "sendNotification");
            verify(seriesRepository).save(series);
        }

        @Test
        void episodeNotFound() {
            givenVars("EPISODE", "series-1", "/videos/series-1/ep1.mkv");
            when(seriesRepository.findInProgressById("series-1")).thenReturn(java.util.Optional.empty());

            assertState(sut.markWatched(execution), "error");
            verify(execution).setVariable(eq(MarkWatchedWorkflow.VAR_ERROR_MESSAGE), anyString());
        }

        @Test
        @DisplayName("EPISODE markEpisodeWatched false → error")
        void episodeMarkWatchedFalse() {
            givenVars("EPISODE", "series-1", "/videos/series-1/ep1.mkv");
            var series = org.mockito.Mockito.mock(Series.class);
            when(seriesRepository.findInProgressById("series-1")).thenReturn(java.util.Optional.of(series));
            when(series.markEpisodeWatched("/videos/series-1/ep1.mkv")).thenReturn(false);

            assertState(sut.markWatched(execution), "error");
            verify(seriesRepository, org.mockito.Mockito.never()).save(series);
        }

        @Test
        void movieMarkWatchedThrows() {
            givenVars("MOVIE", "movie-1", "/videos/movie.mkv");
            doThrow(new RuntimeException("boom")).when(movieRepository).markWatched(any(), any());

            assertState(sut.markWatched(execution), "error");
            verify(execution).setVariable(eq(MarkWatchedWorkflow.VAR_ERROR_MESSAGE), anyString());
        }
    }

    @Nested
    class SendNotification {

        @Test
        void success_movesToWatched() {
            when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_PATH)).thenReturn("/videos/series-1/ep1.mkv");
            when(nodeRedNotifier.sendNotification("/videos/series-1/ep1.mkv")).thenReturn(null);

            assertState(sut.sendNotification(execution), "watched");
        }

        @Test
        void failure_retries() {
            when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_PATH)).thenReturn("/videos/series-1/ep1.mkv");
            when(nodeRedNotifier.sendNotification("/videos/series-1/ep1.mkv")).thenReturn("Unable to send notification due to boom");

            var action = sut.sendNotification(execution);
            assertThat(action.isRetry()).isTrue();
            verify(execution).setVariable(eq(MarkWatchedWorkflow.VAR_ERROR_MESSAGE), anyString());
        }
    }

    @Nested
    class FinalStates {

        @Test
        void finalStates_noop() {
            when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_ID)).thenReturn("series-1");
            when(execution.getWorkflowInstanceExternalId()).thenReturn("ext-1");
            sut.watched(execution);
            sut.error(execution);
        }
    }

    @Nested
    class NotificationToggle {

        @Test
        void notificationDisabled_directWatched() {
            when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_TYPE)).thenReturn("MOVIE");
            when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_ID)).thenReturn("movie-1");
            when(execution.getVariable(MarkWatchedWorkflow.VAR_SEND_NOTIFICATION, Boolean.class)).thenReturn(Boolean.FALSE);
            when(execution.getVariable(MarkWatchedWorkflow.VAR_VIDEO_PATH)).thenReturn("/videos/movie.mkv");

            assertState(sut.markWatched(execution), "watched");
            verify(nodeRedNotifier, org.mockito.Mockito.never()).sendNotification(any());
        }
    }
}