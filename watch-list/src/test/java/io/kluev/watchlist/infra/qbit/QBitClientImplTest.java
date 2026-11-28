package io.kluev.watchlist.infra.qbit;

import io.kluev.watchlist.app.downloadcontent.ContentItemIdentity;
import io.kluev.watchlist.app.downloadcontent.TorrentMetadata;
import io.kluev.watchlist.infra.config.props.QBitClientProperties;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.client.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link QBitClientImpl} against a {@link MockWebServer} standing in for
 * qBittorrent's Web API — pins the existing client behavior (magnet-task.md, phase 1).
 */
class QBitClientImplTest {

    private static final ContentItemIdentity IDENTITY = new ContentItemIdentity("kinopoisk-t100");
    private static final String MAGNET_LINK =
            "magnet:?xt=urn:btih:a1b2c3d4e5f6a7b8a1b2c3d4e5f6a7b8&dn=The.Walking.Dead.Dead.City.S01";
    private static final String TORR_HASH = "a1b2c3d4e5f6a7b8a1b2c3d4e5f6a7b8";
    private static final String CONTENT_PATH = "/downloads/The.Walking.Dead.Dead.City.S01";

    private static final String PENDING_METADATA_JSON =
            """
            {"infohash_v1":"%s","infohash_v2":"f1e2d3c4b5a6f7e8f1e2d3c4b5a6f7e8","hash":"%s"}
            """.formatted(TORR_HASH, TORR_HASH);

    private static final String FULL_METADATA_JSON =
            """
            {
              "infohash_v1": "%s",
              "infohash_v2": "f1e2d3c4b5a6f7e8f1e2d3c4b5a6f7e8",
              "hash": "%s",
              "info": {
                "name": "The.Walking.Dead.Dead.City.S01E01.1080p",
                "length": 7340032000,
                "piece_length": 4194304,
                "pieces_num": 1750,
                "private": false,
                "files": [
                  {"path": "The.Walking.Dead.Dead.City.S01E01.1080p.mkv", "length": 7340032000}
                ]
              },
              "trackers": [{"url": "http://tracker.example/announce", "tier": 0}],
              "webseeds": [],
              "comment": "unit-test"
            }
            """.formatted(TORR_HASH, TORR_HASH);

    private MockWebServer server;
    private QBitClientProperties properties;
    private QBitClientImpl client;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        properties = new QBitClientProperties();
        // strip the trailing slash to mirror the production config (http://host:port)
        var baseUrl = server.url("/").toString();
        properties.setUrl(baseUrl.substring(0, baseUrl.length() - 1));
        properties.setMetadataTimeout(Duration.ofMillis(500));
        client = new QBitClientImpl(RestClient.builder().build(), properties);
        // shrink the poll interval so polling tests do not sleep 15 s per attempt
        client.metadataPollInterval = Duration.ofMillis(10);
    }

    @AfterEach
    void tearDown() throws Exception {
        server.shutdown();
    }

    // ---------- fetchMetadataOnce ----------

    @Test
    void fetchMetadataOnce_parsesFullMetadata_on200() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody(FULL_METADATA_JSON));

        TorrentMetadata metadata = client.fetchMetadataOnce(MAGNET_LINK);

        assertThat(metadata).isNotNull();
        assertThat(metadata.name()).isEqualTo("The.Walking.Dead.Dead.City.S01E01.1080p");
        assertThat(metadata.totalSize()).isEqualTo(7340032000L);
        assertThat(metadata.infoHashV1()).isEqualTo(TORR_HASH);
        assertThat(metadata.infoHashV2()).isEqualTo("f1e2d3c4b5a6f7e8f1e2d3c4b5a6f7e8");
        assertThat(metadata.files()).hasSize(1);
        assertThat(metadata.files().getFirst().path()).isEqualTo("The.Walking.Dead.Dead.City.S01E01.1080p.mkv");
        assertThat(metadata.files().getFirst().size()).isEqualTo(7340032000L);

        var recorded = server.takeRequest();
        assertThat(recorded.getMethod()).isEqualTo("POST");
        assertThat(recorded.getPath()).isEqualTo("/api/v2/torrents/fetchMetadata");
        assertThat(recorded.getHeader("Content-Type")).contains("application/x-www-form-urlencoded");
        assertThat(recorded.getBody().readUtf8())
                .isEqualTo("source=" + URLEncoder.encode(MAGNET_LINK, StandardCharsets.UTF_8));
    }

    @Test
    void fetchMetadataOnce_returnsNull_on202() {
        server.enqueue(new MockResponse().setResponseCode(202).setBody(PENDING_METADATA_JSON));

        assertThat(client.fetchMetadataOnce(MAGNET_LINK)).isNull();
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @Test
    void fetchMetadataOnce_throwsDescriptiveException_on400() {
        server.enqueue(new MockResponse().setResponseCode(400).setBody("unable to parse source"));

        assertThatThrownBy(() -> client.fetchMetadataOnce(MAGNET_LINK))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Unable to fetch torrent metadata")
                .hasMessageContaining("400");
    }

    // ---------- fetchMetadata polling ----------

    @Test
    void fetchMetadata_pollsUntilResolved() {
        server.enqueue(new MockResponse().setResponseCode(202).setBody(PENDING_METADATA_JSON));
        server.enqueue(new MockResponse().setResponseCode(202).setBody(PENDING_METADATA_JSON));
        server.enqueue(new MockResponse().setResponseCode(200).setBody(FULL_METADATA_JSON));

        var metadata = client.fetchMetadata(MAGNET_LINK, Duration.ofSeconds(5));

        assertThat(metadata).isNotNull();
        assertThat(metadata.name()).isEqualTo("The.Walking.Dead.Dead.City.S01E01.1080p");
        assertThat(metadata.totalSize()).isEqualTo(7340032000L);
        assertThat(server.getRequestCount()).isEqualTo(3);
    }

    @Test
    void fetchMetadata_returnsNull_onTimeout() {
        server.setDispatcher(alwaysPendingMetadataDispatcher());

        var metadata = client.fetchMetadata(MAGNET_LINK, Duration.ofMillis(200));

        assertThat(metadata).isNull();
        assertThat(server.getRequestCount()).isGreaterThanOrEqualTo(2);
    }

    // ---------- addTorrByFilePaused ----------

    @Test
    void addTorrByFilePaused_uploadsTorrentFilePart(@TempDir Path tempDir) throws Exception {
        var torrentFile = Files.write(tempDir.resolve("movie.torrent"), "fake-torrent-bytes".getBytes(StandardCharsets.UTF_8));
        server.enqueue(infoResponse("[]"));                       // pre-check: not present yet
        server.enqueue(new MockResponse().setResponseCode(200).setBody("Ok.")); // torrents/add
        server.enqueue(infoResponse(torrInfoJson(CONTENT_PATH))); // post-add lookup

        var enqueued = client.addTorrByFilePaused(torrentFile.toString(), IDENTITY);

        assertThat(enqueued.infoHash()).isEqualTo(TORR_HASH);
        assertThat(enqueued.contentPath()).isEqualTo(CONTENT_PATH);

        server.takeRequest(); // pre-check lookup
        var addRequest = server.takeRequest();
        assertThat(addRequest.getPath()).isEqualTo("/api/v2/torrents/add");
        var body = addRequest.getBody().readUtf8();
        assertThat(body).contains("name=\"torrents\"");
        assertThat(body).contains("movie.torrent");
        assertThat(body).contains("fake-torrent-bytes");
        assertThat(body).contains("name=\"tags\"");
        assertThat(body).contains("id=" + IDENTITY.value());
        assertThat(body).doesNotContain("name=\"urls\"");
    }

    @Test
    void addTorrByFilePaused_failsBody_throwsDescriptiveException(@TempDir Path tempDir) throws Exception {
        var torrentFile = Files.write(tempDir.resolve("movie.torrent"), "fake-torrent-bytes".getBytes(StandardCharsets.UTF_8));
        server.enqueue(infoResponse("[]")); // pre-check
        server.enqueue(new MockResponse().setResponseCode(200).setBody("Fails."));

        assertThatThrownBy(() -> client.addTorrByFilePaused(torrentFile.toString(), IDENTITY))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Unable to add torrent")
                .hasMessageContaining("Fails.");
    }

    // ---------- addTorrByLinkPaused ----------

    @Test
    void addTorrByLinkPaused_fetchesMetadataFirst_thenAddsViaUrls() throws Exception {
        server.enqueue(infoResponse("[]"));                       // pre-check: not present yet
        server.enqueue(new MockResponse().setResponseCode(200).setBody(FULL_METADATA_JSON)); // fetchMetadata
        server.enqueue(new MockResponse().setResponseCode(200).setBody("Ok.")); // torrents/add
        server.enqueue(infoResponse(torrInfoJson(CONTENT_PATH))); // post-add lookup

        var enqueued = client.addTorrByLinkPaused(MAGNET_LINK, IDENTITY);

        assertThat(enqueued.infoHash()).isEqualTo(TORR_HASH);
        assertThat(enqueued.contentPath()).isEqualTo(CONTENT_PATH);

        server.takeRequest(); // pre-check lookup
        var fetchRequest = server.takeRequest();
        assertThat(fetchRequest.getPath()).isEqualTo("/api/v2/torrents/fetchMetadata");

        var addRequest = server.takeRequest();
        assertThat(addRequest.getPath()).isEqualTo("/api/v2/torrents/add");
        var body = addRequest.getBody().readUtf8();
        assertThat(body).contains("name=\"urls\"");
        assertThat(body).contains(MAGNET_LINK);
        assertThat(body).doesNotContain("name=\"torrents\"");

        var postAddLookup = server.takeRequest(1, TimeUnit.SECONDS);
        assertThat(postAddLookup).isNotNull();
        assertThat(postAddLookup.getPath()).startsWith("/api/v2/torrents/info");
    }

    @Test
    void addTorrByLinkPaused_rejectsUnsupportedLink_beforeAnyRequest() {
        assertThatThrownBy(() -> client.addTorrByLinkPaused("ftp://example.com/movie.torrent", IDENTITY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported torrent link");
        assertThatThrownBy(() -> client.addTorrByLinkPaused("not-a-link-at-all", IDENTITY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported torrent link");
        assertThatThrownBy(() -> client.addTorrByLinkPaused("  ", IDENTITY))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(server.getRequestCount()).isZero();
    }

    @Test
    void addTorrByLinkPaused_metadataTimeout_throwsAndNeverAdds() throws Exception {
        properties.setMetadataTimeout(Duration.ofMillis(200));
        var addRequests = new AtomicInteger(0);
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if (request.getPath().startsWith("/api/v2/torrents/info")) {
                    return infoResponse("[]");
                }
                if (request.getPath().equals("/api/v2/torrents/fetchMetadata")) {
                    return new MockResponse().setResponseCode(202).setBody(PENDING_METADATA_JSON);
                }
                if (request.getPath().equals("/api/v2/torrents/add")) {
                    addRequests.incrementAndGet();
                    return new MockResponse().setResponseCode(200).setBody("Ok.");
                }
                return new MockResponse().setResponseCode(404);
            }
        });

        assertThatThrownBy(() -> client.addTorrByLinkPaused(MAGNET_LINK, IDENTITY))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Unable to fetch metadata")
                .hasMessageContaining("NOT added");

        assertThat(addRequests.get()).isZero();
    }

    // ---------- findByIdTagOrNull ----------

    @Test
    void findByIdTagOrNull_mapsContentPath_andRejectsBlank() {
        server.enqueue(infoResponse(torrInfoJson(CONTENT_PATH)));
        var torr = client.findByIdTagOrNull(IDENTITY);
        assertThat(torr).isNotNull();
        assertThat(torr.infoHash()).isEqualTo(TORR_HASH);
        assertThat(torr.contentPath()).isEqualTo(CONTENT_PATH);
        assertThat(torr.isFinished()).isFalse();

        // strict invariant: a torrent without a resolved content path cannot be represented
        server.enqueue(infoResponse(torrInfoJson("   ")));
        assertThatThrownBy(() -> client.findByIdTagOrNull(IDENTITY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("contentPath");
    }

    @Test
    void findByIdTagOrNull_returnsNull_whenNoTorrMatchesTag() {
        server.enqueue(infoResponse("[]"));

        assertThat(client.findByIdTagOrNull(IDENTITY)).isNull();
    }

    // ---------- helpers ----------

    private static MockResponse infoResponse(String body) {
        return new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(body);
    }

    private static String torrInfoJson(String contentPath) {
        return """
                [{"hash":"%s","content_path":"%s","completion_on":0,"size":1024}]
                """.formatted(TORR_HASH, contentPath);
    }

    private Dispatcher alwaysPendingMetadataDispatcher() {
        return new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                return new MockResponse().setResponseCode(202).setBody(PENDING_METADATA_JSON);
            }
        };
    }
}
