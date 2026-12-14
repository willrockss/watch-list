package io.kluev.watchlist.app.downloadcontent;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.kluev.watchlist.app.downloadcontent.event.ContentItemDownloadFinishedEvent;
import io.kluev.watchlist.app.downloadcontent.event.ContentItemDownloadStartedEvent;
import io.kluev.watchlist.app.downloadcontent.event.ContentItemEnqueuedEvent;
import io.kluev.watchlist.app.downloadcontent.event.DownloadContentProcessStatusChangedEvent;
import io.kluev.watchlist.app.event.ContentSelectedForDownload;
import io.kluev.watchlist.domain.MovieItem;
import io.kluev.watchlist.domain.MovieRepository;
import io.kluev.watchlist.infra.downloadcontent.DownloadContentProcessDao;
import io.kluev.watchlist.infra.downloadcontent.DownloadContentProcessDbRecord;
import io.kluev.watchlist.infra.googlesheet.clientimpl.GoogleSheetsClient;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.EventPublication.Status;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.modulith.events.core.EventPublicationRepository;
import org.springframework.modulith.events.core.TargetEventPublication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.unit.DataSize;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.kluev.watchlist.app.downloadcontent.DownloadContentProcessStatus.FINISHED;
import static io.kluev.watchlist.app.downloadcontent.DownloadContentProcessStatus.INITIAL;
import static io.kluev.watchlist.app.downloadcontent.DownloadContentProcessStatus.PAUSED;
import static io.kluev.watchlist.app.downloadcontent.DownloadContentProcessStatus.PROCESSING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@EnableScheduling
@SuppressWarnings("unused")
@Tag("IntegrationTest")
@Testcontainers
@SpringBootTest(properties = {
        "download.tick=1d",
        "spring.temporal.start-workers=false",
        "logging.level.org.springframework.modulith=TRACE",
        "logging.level.org.springframework.context.event=TRACE",
        "logging.level.org.springframework.transaction.event=TRACE"
})
class DownloadProcessCoordinatorIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgreSQL = new PostgreSQLContainer("postgres:14");

    // nflow.db.* is forwarded from spring.datasource.* via placeholders in application.yaml.
    // @ServiceConnection supplies the container connection through a ConnectionDetails bean only,
    // not through the Environment, so mirror the container settings into spring.datasource.*
    // to keep the placeholders (and thus the nflow pool) pointed at the container.
    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgreSQL::getJdbcUrl);
        registry.add("spring.datasource.username", postgreSQL::getUsername);
        registry.add("spring.datasource.password", postgreSQL::getPassword);
    }

    private static final String TORR_HASH = "0123456789abcdef0123456789abcdef01234567";
    private static final String CONTENT_PATH = "/downloads/movie";
    private static final String MAGNET_LINK =
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Movie+A"
                    + "&tr=udp%3A%2F%2Ftracker.example.org%3A1337%2Fannounce"
                    + "&tr=udp%3A%2F%2Ftracker2.example.org%3A6969%2Fannounce";

    @Autowired
    private DownloadProcessCoordinator coordinator;
    @Autowired
    private DownloadContentProcessDao dao;
    @Autowired
    private JdbcClient jdbcClient;
    @Autowired
    private ApplicationEventPublisher eventPublisher;
    @Autowired
    private EventRecorder eventRecorder;
    @Autowired
    private FailedEventPublications failedEventPublications;
    @Autowired
    private EventPublicationRepository publicationRepository;
    @Autowired
    private TransactionOperations tx;

    @MockitoBean
    private QBitClient qBitClient;
    @MockitoBean
    private MovieRepository movieRepository;
    @MockitoBean
    private GoogleSheetsClient googleSheetsClient;

    private final Map<ch.qos.logback.classic.Logger, ListAppender<ILoggingEvent>> logAppenders = new HashMap<>();

    @BeforeEach
    void setUp() {
        jdbcClient.sql("DELETE FROM download_content_process").update();
        publicationRepository.deleteCompletedPublications();
        publicationRepository.deletePublications(publicationRepository.findIncompletePublications().stream()
                .map(EventPublication::getIdentifier)
                .toList());
        resetCoordinatorCache();
        eventRecorder.clear();

        when(qBitClient.isAvailable()).thenReturn(true);
        when(qBitClient.getFreeSpaceOnDisk()).thenReturn(DataSize.ofGigabytes(200));
        when(movieRepository.getMoviesReadyToWatch()).thenReturn(List.of());
        when(qBitClient.addTorrByFilePaused(anyString(), any(ContentItemIdentity.class)))
                .thenReturn(new EnqueuedTorr(TORR_HASH, CONTENT_PATH, 0, 1024L));
        when(qBitClient.addTorrByLinkPaused(anyString(), any(ContentItemIdentity.class)))
                .thenReturn(new EnqueuedTorr(TORR_HASH, CONTENT_PATH, 0, 1024L));
        when(qBitClient.findByIdTagOrNull(any(ContentItemIdentity.class)))
                .thenReturn(new EnqueuedTorr(TORR_HASH, CONTENT_PATH, 0, 1024L));

        var isRunning = (AtomicBoolean) ReflectionTestUtils.getField(
                coordinator,
                "isRunning"
        );
        isRunning.set(false);
    }

    @AfterEach
    void tearDown() {
        logAppenders.forEach(Logger::detachAppender);
        logAppenders.clear();
    }

    @Test
    void contentSelected_event_persistsInitialProcess() {
        // given
        var isRunning = (AtomicBoolean) ReflectionTestUtils.getField(
                coordinator,
                "isRunning"
        );
        isRunning.set(true);

        // when
        publishContentSelected(MovieItem.create("Movie A", "Movie A", 2024, "kinopoisk-t010"),
                "/tmp/t010.torrent", null);

        // then
        var record = awaitRow("kinopoisk-t010");

        assertThat(record.status()).isEqualTo(INITIAL.name());
        assertThat(record.contentItemIdentity()).isEqualTo("kinopoisk-t010");
        assertThat(record.torrFilePath()).isEqualTo("/tmp/t010.torrent");
    }

    @Test
    void linkSelected_event_persistsInitialProcessWithLink() {
        // given
        var isRunning = (AtomicBoolean) ReflectionTestUtils.getField(
                coordinator,
                "isRunning"
        );
        isRunning.set(true);

        // when
        publishContentSelected(MovieItem.create("Movie B", "Movie B", 2024, "kinopoisk-t012"),
                null, MAGNET_LINK);

        // then
        var record = awaitRow("kinopoisk-t012");

        assertThat(record.status()).isEqualTo(INITIAL.name());
        assertThat(record.contentItemIdentity()).isEqualTo("kinopoisk-t012");
        assertThat(record.torrFilePath()).isNull();
        assertThat(record.link()).isEqualTo(MAGNET_LINK);
    }

    // ------------------------------------------------------------------
    // Durable event publication (Spring Modulith event publication registry).
    // ContentSelectedForDownload is consumed by a transactional event listener,
    // so the registry records an event_publication row that is only completed
    // once the coordinator has persisted the process.
    // ------------------------------------------------------------------
    @Test
    void contentSelected_event_isRecordedAndCompletedInPublicationRegistry() {
        publishContentSelected(MovieItem.create("Movie A", "Movie A", 2024, "kinopoisk-t060"),
                "/tmp/t060.torrent", null);

        awaitRow("kinopoisk-t060");
        var publication = awaitPublicationWithStatus("kinopoisk-t060", Status.COMPLETED);

        assertThat(publication.getEvent()).isInstanceOf(ContentSelectedForDownload.class);
        assertThat(publication.getTargetIdentifier().getValue()).contains("DownloadProcessCoordinator.handle");
        assertThat(publication.getCompletionDate()).isPresent();
    }

    @Test
    void failedListener_leavesPublicationIncomplete_andIsResubmitted() {
        // Given the listener cannot persist its process (the content item identity already exists,
        // violating the unique constraint) the event publication must stay incomplete.
        save(process("kinopoisk-t061"));

        publishContentSelected(MovieItem.create("Movie A", "Movie A", 2024, "kinopoisk-t061"),
                "/tmp/t061.torrent", null);

        var failed = awaitPublicationWithStatus("kinopoisk-t061", Status.FAILED);
        assertThat(failed.getCompletionDate()).isEmpty();

        // When the blocking condition is removed and the failed publication is resubmitted...
        jdbcClient.sql("DELETE FROM download_content_process WHERE content_item_identity = :identity")
                .param("identity", "kinopoisk-t061")
                .update();
        failedEventPublications.resubmit(ResubmissionOptions.defaults());

        // ...then the listener runs again and the process is persisted, completing the publication.
        var record = awaitRow("kinopoisk-t061");
        assertThat(record.torrFilePath()).isEqualTo("/tmp/t061.torrent");
        awaitPublicationWithStatus("kinopoisk-t061", Status.COMPLETED);
    }

    private TargetEventPublication awaitPublicationWithStatus(String identity, Status status) {
        try {
            return Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .pollInterval(Duration.ofMillis(100))
                    .until(() -> publicationRepository.findByStatus(status).stream()
                                    .filter(it -> it.getEvent() instanceof ContentSelectedForDownload event
                                            && identity.equals(event.movieItem().getExternalId()))
                                    .findFirst(),
                            Optional::isPresent)
                    .orElseThrow();
        } catch (ConditionTimeoutException e) {
            throw new AssertionError(
                    "No '" + status + "' event publication appeared within timeout for " + identity, e);
        }
    }

    void publishContentSelected(MovieItem movieItem, String torrFilename, String link) {
        tx.executeWithoutResult(s ->
                eventPublisher.publishEvent(new ContentSelectedForDownload(movieItem, torrFilename, link)));
    }

    @Test
    void linkOnlyProcess_survivesStatusUpdateRoundTrip_linkKept() {
        when(movieRepository.getMoviesReadyToWatch())
                .thenReturn(List.of(mock(MovieItem.class), mock(MovieItem.class), mock(MovieItem.class), mock(MovieItem.class)));
        save(linkProcess("kinopoisk-t013"));

        coordinator.tick(); // enqueuePaused -> PAUSED, start blocked by ready-to-watch quota

        var record = dbRow("kinopoisk-t013");
        assertThat(record.status()).isEqualTo(PAUSED.name());
        assertThat(record.torrFilePath()).isNull();
        assertThat(record.link()).isEqualTo(MAGNET_LINK);
        assertThat(record.torrInfoHash()).isEqualTo(TORR_HASH);
        assertThat(record.contentPath()).isEqualTo(CONTENT_PATH);
        verify(qBitClient).addTorrByLinkPaused(MAGNET_LINK, new ContentItemIdentity("kinopoisk-t013"));
        verify(qBitClient, never()).addTorrByFilePaused(anyString(), any(ContentItemIdentity.class));
        verify(qBitClient, never()).start(any(EnqueuedTorr.class));
    }

    @Test
    void initialProcess_whenGatesPass_singleTickEnqueuesAndStarts() {
        save(process("kinopoisk-t011"));

        coordinator.tick();

        var record = dbRow("kinopoisk-t011");
        assertThat(record.status()).isEqualTo(PROCESSING.name());
        assertThat(record.torrInfoHash()).isEqualTo(TORR_HASH);
        assertThat(record.contentPath()).isEqualTo(CONTENT_PATH);
        verify(qBitClient).addTorrByFilePaused("/tmp/kinopoisk-t011.torrent", new ContentItemIdentity("kinopoisk-t011"));
        verify(qBitClient).start(any(EnqueuedTorr.class));
        assertThat(eventRecorder.enqueued()).hasSize(1);
        assertThat(eventRecorder.started()).hasSize(1);
    }

    @Test
    void initialProcess_whenQuotaReached_isStillEnqueuedPausedButNotStarted() {
        when(movieRepository.getMoviesReadyToWatch())
                .thenReturn(List.of(mock(MovieItem.class), mock(MovieItem.class), mock(MovieItem.class), mock(MovieItem.class)));
        save(process("kinopoisk-t020"));

        coordinator.tick();

        var record = dbRow("kinopoisk-t020");
        assertThat(record.status()).isEqualTo(PAUSED.name());
        assertThat(record.torrInfoHash()).isEqualTo(TORR_HASH);
        assertThat(record.contentPath()).isEqualTo(CONTENT_PATH);
        verify(qBitClient).addTorrByFilePaused(anyString(), any(ContentItemIdentity.class));
        verify(qBitClient, never()).start(any(EnqueuedTorr.class));
        assertThat(eventRecorder.enqueued()).hasSize(1);
        assertThat(eventRecorder.started()).isEmpty();
    }

    @Test
    void initialProcess_whenDiskSpaceInsufficient_isStillEnqueuedPausedButNotStarted() {
        when(qBitClient.getFreeSpaceOnDisk()).thenReturn(DataSize.ofGigabytes(1));
        save(process("kinopoisk-t021"));

        coordinator.tick();

        var record = dbRow("kinopoisk-t021");
        assertThat(record.status()).isEqualTo(PAUSED.name());
        assertThat(record.torrInfoHash()).isEqualTo(TORR_HASH);
        verify(qBitClient).addTorrByFilePaused(anyString(), any(ContentItemIdentity.class));
        verify(qBitClient, never()).start(any(EnqueuedTorr.class));
        assertThat(eventRecorder.enqueued()).hasSize(1);
    }

    @Test
    void pausedProcess_withFailingGate_secondTickStaysPausedWithoutReEnqueueOrRelog() {
        when(qBitClient.getFreeSpaceOnDisk()).thenReturn(DataSize.ofGigabytes(1));
        save(process("kinopoisk-t022"));
        var logs = attachCoordinatorLogs();

        coordinator.tick();
        coordinator.tick();

        var record = dbRow("kinopoisk-t022");
        assertThat(record.status()).isEqualTo(PAUSED.name());
        verify(qBitClient, times(1)).addTorrByFilePaused(anyString(), any(ContentItemIdentity.class));
        verify(qBitClient, never()).start(any(EnqueuedTorr.class));
        assertThat(eventRecorder.enqueued()).hasSize(1);
        assertThat(logs.list.stream()
                .filter(e -> e.getFormattedMessage().contains("disk space to start"))
                .count()).isEqualTo(1);
    }

    @Test
    void whenDiskSpaceQueryFails_treatedAsInsufficient_failSafe_noStart() {
        when(qBitClient.getFreeSpaceOnDisk()).thenThrow(new RuntimeException("boom"));
        save(process("kinopoisk-t023"));

        coordinator.tick();

        var record = dbRow("kinopoisk-t023");
        assertThat(record.status()).isEqualTo(PAUSED.name());
        verify(qBitClient, never()).start(any(EnqueuedTorr.class));
    }

    @Test
    void whenQBitUnavailable_wholeTickSkipped() {
        when(qBitClient.isAvailable()).thenReturn(false);
        save(process("kinopoisk-t024"));

        coordinator.tick();

        var record = dbRow("kinopoisk-t024");
        assertThat(record.status()).isEqualTo(INITIAL.name());
        verify(qBitClient, never()).addTorrByFilePaused(anyString(), any(ContentItemIdentity.class));
        verify(qBitClient, never()).start(any(EnqueuedTorr.class));
        assertThat(eventRecorder.all()).isEmpty();
    }

    @Test
    void processingProcess_withFinishedTorrent_movesToFinishedAndPublishes() {
        when(qBitClient.findByIdTagOrNull(any(ContentItemIdentity.class)))
                .thenReturn(new EnqueuedTorr(TORR_HASH, CONTENT_PATH, 50, 1024L));
        save(processingProcess("kinopoisk-t030"));
        persistEnqueueState("kinopoisk-t030");

        coordinator.tick();

        assertThat(dbRow("kinopoisk-t030").status()).isEqualTo(FINISHED.name());
        assertThat(eventRecorder.finished()).hasSize(1);
        assertThat(eventRecorder.statusChanged()).hasSize(1);
        assertThat(eventRecorder.statusChanged().getFirst().status()).isEqualTo(FINISHED);
        assertThat(eventRecorder.statusChanged().getFirst().identity())
                .isEqualTo(new ContentItemIdentity("kinopoisk-t030"));
        assertThat(eventRecorder.statusChanged().getFirst().contentPath()).isEqualTo(CONTENT_PATH);
    }

    @Test
    void processingProcess_withRunningTorrent_staysProcessing_noEvent() {
        save(processingProcess("kinopoisk-t031"));

        coordinator.tick();

        assertThat(dbRow("kinopoisk-t031").status()).isEqualTo(PROCESSING.name());
        assertThat(eventRecorder.all()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Phase 5 — coordinator end-to-end tests with a mocked QBitClient.
    // 5.3/5.4 are adapted to the revised decisions from phase 2: the strict
    // contentPath invariant (a null path is a hard error, the process stays
    // INITIAL and is retried) replaced start() polling, so there is no
    // "PAUSED with null content_path" and no polling-based started event.
    // ------------------------------------------------------------------

    @Test
    void linkOnlyProcess_whenGatesPass_singleTickEnqueuesAndStarts() {
        save(linkProcess("kinopoisk-t040"));

        coordinator.tick();

        var record = dbRow("kinopoisk-t040");
        assertThat(record.status()).isEqualTo(PROCESSING.name());
        assertThat(record.torrInfoHash()).isEqualTo(TORR_HASH);
        assertThat(record.contentPath()).isEqualTo(CONTENT_PATH);
        verify(qBitClient).addTorrByLinkPaused(MAGNET_LINK, new ContentItemIdentity("kinopoisk-t040"));
        verify(qBitClient, never()).addTorrByFilePaused(anyString(), any(ContentItemIdentity.class));
        verify(qBitClient).start(any(EnqueuedTorr.class));
        assertThat(eventRecorder.enqueued()).hasSize(1);
        assertThat(eventRecorder.started()).hasSize(1);
        assertThat(eventRecorder.started().getFirst().contentPath()).isEqualTo(CONTENT_PATH);
        // same tick: enqueue (INITIAL -> PAUSED) then start (PAUSED -> PROCESSING)
        assertThat(eventRecorder.statusChanged())
                .extracting(DownloadContentProcessStatusChangedEvent::status)
                .containsExactly(PAUSED, PROCESSING);
        assertThat(eventRecorder.statusChanged().getLast().contentPath()).isEqualTo(CONTENT_PATH);
    }

    @Test
    void linkProcess_enqueuePausedThrows_propagates_noEvents_staysInitial() {
        when(qBitClient.addTorrByLinkPaused(anyString(), any(ContentItemIdentity.class)))
                .thenThrow(new RuntimeException("Unable to fetch metadata for " + MAGNET_LINK));
        save(linkProcess("kinopoisk-t041"));

        assertThatThrownBy(() -> coordinator.tick())
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Unable to fetch metadata");

        assertThat(dbRow("kinopoisk-t041").status()).isEqualTo(INITIAL.name());
        verify(qBitClient, never()).addTorrByFilePaused(anyString(), any(ContentItemIdentity.class));
        assertThat(eventRecorder.all()).isEmpty();
    }

    @Test
    void linkProcess_enqueueFailure_isRetriedOnNextTick() {
        // A failed enqueue (e.g. metadata timeout) is a hard error: the process stays
        // INITIAL and is retried on the next tick — the add is idempotent by tag.
        when(qBitClient.addTorrByLinkPaused(anyString(), any(ContentItemIdentity.class)))
                .thenThrow(new RuntimeException("metadata timeout"))
                .thenReturn(new EnqueuedTorr(TORR_HASH, CONTENT_PATH, 0, 1024L));
        save(linkProcess("kinopoisk-t042"));

        assertThatThrownBy(() -> coordinator.tick()).hasMessageContaining("metadata timeout");
        assertThat(dbRow("kinopoisk-t042").status()).isEqualTo(INITIAL.name());
        assertThat(eventRecorder.all()).isEmpty();

        coordinator.tick();

        var record = dbRow("kinopoisk-t042");
        assertThat(record.status()).isEqualTo(PROCESSING.name());
        verify(qBitClient, times(2)).addTorrByLinkPaused(MAGNET_LINK, new ContentItemIdentity("kinopoisk-t042"));
        assertThat(eventRecorder.enqueued()).hasSize(1);
        assertThat(eventRecorder.started()).hasSize(1);
    }

    @Test
    void pausedLinkProcess_start_publishesStartedEventWithResolvedContentPath() {
        // The content path is resolved at enqueue time (metadata fetched before add) and
        // persisted, so the later start publishes the already-resolved path — no polling.
        when(movieRepository.getMoviesReadyToWatch())
                .thenReturn(List.of(mock(MovieItem.class), mock(MovieItem.class), mock(MovieItem.class), mock(MovieItem.class)));
        save(linkProcess("kinopoisk-t043"));

        coordinator.tick(); // quota full: enqueuePaused only -> PAUSED with resolved content path

        var paused = dbRow("kinopoisk-t043");
        assertThat(paused.status()).isEqualTo(PAUSED.name());
        assertThat(paused.contentPath()).isEqualTo(CONTENT_PATH);
        assertThat(eventRecorder.started()).isEmpty();

        when(movieRepository.getMoviesReadyToWatch()).thenReturn(List.of());
        resetCoordinatorCache(); // force cache refresh so the released quota is picked up
        coordinator.tick();      // gates pass: start the paused torrent

        var record = dbRow("kinopoisk-t043");
        assertThat(record.status()).isEqualTo(PROCESSING.name());
        verify(qBitClient).start(any(EnqueuedTorr.class));
        assertThat(eventRecorder.enqueued()).hasSize(1);
        assertThat(eventRecorder.started()).hasSize(1);
        assertThat(eventRecorder.started().getFirst().identity())
                .isEqualTo(new ContentItemIdentity("kinopoisk-t043"));
        assertThat(eventRecorder.started().getFirst().contentPath()).isEqualTo(CONTENT_PATH);
    }

    @Test
    void pausedLinkProcess_whenTorrentNotFound_startThrows_noStartedEvent_staysPaused() {
        when(qBitClient.findByIdTagOrNull(any(ContentItemIdentity.class))).thenReturn(null);
        save(pausedLinkProcess("kinopoisk-t044"));

        assertThatThrownBy(() -> coordinator.tick())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unable to find paused torr");

        assertThat(dbRow("kinopoisk-t044").status()).isEqualTo(PAUSED.name());
        verify(qBitClient, never()).start(any(EnqueuedTorr.class));
        assertThat(eventRecorder.started()).isEmpty();
    }

    private DownloadContentProcess process(String identity) {
        return DownloadContentProcess.builder()
                .contentItemIdentity(new ContentItemIdentity(identity))
                .torrFilePath("/tmp/" + identity + ".torrent")
                .build();
    }

    private DownloadContentProcess linkProcess(String identity) {
        return DownloadContentProcess.builder()
                .contentItemIdentity(new ContentItemIdentity(identity))
                .link(MAGNET_LINK)
                .build();
    }

    private DownloadContentProcess processingProcess(String identity) {
        return DownloadContentProcess.builder()
                .contentItemIdentity(new ContentItemIdentity(identity))
                .torrFilePath("/tmp/" + identity + ".torrent")
                .status(PROCESSING)
                .torrInfoHash(TORR_HASH)
                .contentPath(CONTENT_PATH)
                .build();
    }

    /**
     * The DAO INSERT persists only the INITIAL-state columns; content_path/torr_info_hash reach the
     * DB via the enqueue-time UPDATE in the real flow. Emulate that persisted state for fixtures that
     * are inserted directly with a later status.
     */
    private void persistEnqueueState(String identity) {
        jdbcClient.sql(
                "UPDATE download_content_process SET content_path = :contentPath, torr_info_hash = :torrInfoHash "
                        + "WHERE content_item_identity = :identity")
                .param("contentPath", CONTENT_PATH)
                .param("torrInfoHash", TORR_HASH)
                .param("identity", identity)
                .update();
    }

    private DownloadContentProcess pausedLinkProcess(String identity) {
        return DownloadContentProcess.builder()
                .contentItemIdentity(new ContentItemIdentity(identity))
                .link(MAGNET_LINK)
                .status(PAUSED)
                .torrInfoHash(TORR_HASH)
                .contentPath(CONTENT_PATH)
                .build();
    }

    private void save(DownloadContentProcess process) {
        dao.save(process);
    }

    private DownloadContentProcessDbRecord dbRow(String identity) {
         return dao.findByContentItemIdentity(identity)
                .orElseThrow(() -> new AssertionError("No download_content_process row for " + identity));
    }

    private DownloadContentProcessDbRecord awaitRow(String identity) {
        try {
            return Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .pollInterval(Duration.ofMillis(100))
                    .until(() -> dao.findByContentItemIdentity(identity),
                            Optional::isPresent)
                    .orElseThrow();
        } catch (ConditionTimeoutException e) {
            throw new AssertionError(
                    "No download_content_process row appeared within timeout for " + identity, e);
        }
    }

    private ListAppender<ILoggingEvent> attachCoordinatorLogs() {
        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(DownloadProcessCoordinator.class);
        logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        logAppenders.put(logger, appender);
        return appender;
    }

    private void resetCoordinatorCache() {
        var target = AopTestUtils.getUltimateTargetObject(coordinator);
        try {
            Field cacheField = DownloadProcessCoordinator.class.getDeclaredField("activeProcessesCache");
            cacheField.setAccessible(true);
            Object value = cacheField.get(target);
            if (value == null) {
                cacheField.set(target, new ArrayList<DownloadContentProcess>());
            } else {
                ((List<?>) value).clear();
            }
            Field nextUpdateField = DownloadProcessCoordinator.class.getDeclaredField("nextCacheUpdateAfterTimestampMillis");
            nextUpdateField.setAccessible(true);
            nextUpdateField.setLong(target, 0L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to reset coordinator cache", e);
        }
    }

    @TestConfiguration
    static class TestConfig {

        @Bean
        EventRecorder eventRecorder() {
            return new EventRecorder();
        }

    }

    static class EventRecorder {
        private final List<Object> events = Collections.synchronizedList(new ArrayList<>());

        @EventListener({
                ContentItemEnqueuedEvent.class,
                ContentItemDownloadStartedEvent.class,
                ContentItemDownloadFinishedEvent.class,
                DownloadContentProcessStatusChangedEvent.class
        })
        public void record(Object event) {
            events.add(event);
        }

        void clear() {
            events.clear();
        }

        List<ContentItemEnqueuedEvent> enqueued() {
            return events.stream()
                    .filter(ContentItemEnqueuedEvent.class::isInstance)
                    .map(ContentItemEnqueuedEvent.class::cast)
                    .toList();
        }

        List<DownloadContentProcessStatusChangedEvent> statusChanged() {
            return events.stream()
                    .filter(DownloadContentProcessStatusChangedEvent.class::isInstance)
                    .map(DownloadContentProcessStatusChangedEvent.class::cast)
                    .toList();
        }

        List<ContentItemDownloadStartedEvent> started() {
            return events.stream()
                    .filter(ContentItemDownloadStartedEvent.class::isInstance)
                    .map(ContentItemDownloadStartedEvent.class::cast)
                    .toList();
        }

        List<ContentItemDownloadFinishedEvent> finished() {
            return events.stream()
                    .filter(ContentItemDownloadFinishedEvent.class::isInstance)
                    .map(ContentItemDownloadFinishedEvent.class::cast)
                    .toList();
        }

        List<Object> all() {
            return List.copyOf(events);
        }
    }
}