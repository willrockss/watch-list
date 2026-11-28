package io.kluev.watchlist.app.downloadcontent;

import io.kluev.watchlist.infra.config.props.QBitClientProperties;
import io.kluev.watchlist.infra.qbit.QBitClientImpl;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

@Disabled
@Tag("IntegrationTest")
@EnableConfigurationProperties(value = QBitClientProperties.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = {
                QBitClientTestPlaygroundIT.TestConfig.class,
                RestClient.Builder.class,
                QBitClientImpl.class
        },
        properties = {
                "integration.qbit.url=http://localhost:9090",
                "integration.qbit.metadataTimeout=3m"
        }
)
class QBitClientTestPlaygroundIT {

    @Autowired
    private QBitClient qBitClient;

    @Autowired
    private QBitClientProperties qBitClientProperties;

    /**
     * Live magnet fixture: Ubuntu 24.04.3 desktop ISO — a permanent, publicly seeded torrent
     * (DHT + https://torrent.ubuntu.com/announce), so the magnet flow works in any environment
     * with normal P2P connectivity and the torrent never collides with the watch-list content.
     * <p/>
     * NB: the current dev-hosting environment has no outbound P2P peer connectivity, so metadata
     * for torrents that are not already known to the qBittorrent instance never resolves there
     * (fetchMetadata keeps returning HTTP 202 and the add-flow tests time out by design). The
     * fetch-first {@code addTorrByLinkPaused} intentionally adds nothing in that case.
     */
    private static final String TEST_MAGNET_LINK = "magnet:?xt=urn:btih:624cc79c167c33264fab33d9e1df9beccb4001b9&dn=ubuntu-24.04.3-desktop-amd64.iso&tr=https%3A%2F%2Ftorrent.ubuntu.com%2Fannounce";

    @Test
    public void test_add() {
        var torrPath = "/home/alex/Downloads/torr/Головоломка_2_Inside_Out_2_(Келси_Манн)_[2024_комедия_приключения_семейный_WEBRip]_тизер.torrent";
        var torr = qBitClient.addTorrByFilePaused(torrPath, new ContentItemIdentity("inside_out_2"));
        assertThat(torr).isNotNull();
        assertThat(torr.infoHash()).isNotNull();
        assertThat(torr.contentPath()).isNotNull();
    }

    @Test
    public void test_add_magnet() {
        var torr = qBitClient.addTorrByLinkPaused(TEST_MAGNET_LINK, new ContentItemIdentity("inside_out_2_magnet"));
        assertThat(torr).isNotNull();
        assertThat(torr.infoHash()).isNotNull();
        assertThat(torr.contentPath()).isNotNull();
    }

    @Test
    public void test_fetch_metadata_magnet() {
        var metadata = qBitClient.fetchMetadata(TEST_MAGNET_LINK, qBitClientProperties.getMetadataTimeout());
        assertThat(metadata).isNotNull();
        assertThat(metadata.name()).isNotBlank();
        assertThat(metadata.totalSize()).isPositive();
        assertThat(metadata.files()).isNotEmpty();
        assertThat(metadata.infoHashV1()).isNotBlank();
    }

    /**
     * Combined magnet flow: explicit {@code fetchMetadata} warms the per-session metadata cache,
     * then {@code addTorrByLinkPaused} adds the torrent reusing that metadata. The proof of the
     * reuse (a single metadata download) is that {@code content_path} is known immediately after
     * the add — otherwise qBittorrent would still be downloading the metadata and the path would
     * be blank at this point.
     */
    @Test
    public void test_fetch_add_magnet_reuses_metadata() {
        var identity = new ContentItemIdentity("inside_out_2_magnet_combined");
        EnqueuedTorr torr = null;
        try {
            var metadata = qBitClient.fetchMetadata(TEST_MAGNET_LINK, qBitClientProperties.getMetadataTimeout());
            assertThat(metadata).isNotNull();
            assertThat(metadata.name()).isNotBlank();

            torr = qBitClient.addTorrByLinkPaused(TEST_MAGNET_LINK, identity);
            assertThat(torr).isNotNull();
            assertThat(torr.infoHash()).isNotNull();
            assertThat(torr.contentPath()).isNotNull();

            var found = qBitClient.findByIdTagOrNull(identity);
            assertThat(found).isNotNull();
            assertThat(found.contentPath()).isNotNull();
        } finally {
            if (torr != null) {
                qBitClient.deleteWithContent(torr);
            }
        }
    }

    @Test
    public void test_start() {
        var found = qBitClient.findByIdTagOrNull(new ContentItemIdentity("inside_out_2"));
        assertThat(found).isNotNull();
        qBitClient.start(found);
    }

    @Test
    public void find_torr() {
        var found = qBitClient.findByIdTagOrNull(new ContentItemIdentity("inside_out_2"));
        assertThat(found).isNotNull();
    }

    @Test
    public void delete() {
        var found = qBitClient.findByIdTagOrNull(new ContentItemIdentity("inside_out_2"));
        assert found != null;
        qBitClient.deleteWithContent(found);
    }

    @Test
    public void test_available() {
        var isAvailable = qBitClient.isAvailable();
        Assertions.assertThat(isAvailable).isTrue();
    }

    @Test
    public void test_free_space_on_disk() {
        var freeSpace = qBitClient.getFreeSpaceOnDisk();
        Assertions.assertThat(freeSpace).isNotNull();
        Assertions.assertThat(freeSpace.toBytes()).isPositive();
    }

    @TestConfiguration
    public static class TestConfig {
        @Bean
        public RestClient restClient(RestClient.Builder builder) {
            return builder
                    .requestFactory(new HttpComponentsClientHttpRequestFactory())
                    .build();
        }

        @Bean
        public RestClient.Builder restClientBuilder() {
            return RestClient.builder();
        }
    }

}