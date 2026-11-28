package io.kluev.watchlist.app.searchcontent.temporal;

import io.kluev.watchlist.app.DownloadableContentGateway;
import io.kluev.watchlist.app.DownloadableContentInfo;
import io.kluev.watchlist.app.FileContent;
import io.kluev.watchlist.app.chat.ChatGateway;
import io.kluev.watchlist.app.event.ContentSelectedForDownload;
import io.kluev.watchlist.app.searchcontent.SavedContent;
import io.kluev.watchlist.domain.MovieItem;
import io.kluev.watchlist.infra.config.props.SearchContentProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SearchContentActivitiesImplTest {

    private static final String MAGNET_URI = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Terminator.2";

    @TempDir
    Path torrFolder;

    private final DownloadableContentGateway gateway = mock(DownloadableContentGateway.class);
    private final ChatGateway chatGateway = mock(ChatGateway.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

    private MovieItem movie;
    private SearchContentActivitiesImpl activities;

    @BeforeEach
    void setUp() {
        var properties = new SearchContentProperties();
        properties.setTorrFolder(torrFolder.toString());
        activities = new SearchContentActivitiesImpl(properties, gateway, chatGateway, eventPublisher);
        movie = MovieItem.create("Терминатор 2", "Terminator 2", 1991, "kinopoisk-t100");
    }

    @Test
    void downloadAndSave_magnetEntry_returnsLinkWithoutWritingFile() {
        when(gateway.download(any(DownloadableContentInfo.class)))
                .thenReturn(new FileContent("Terminator_2.magnet", MAGNET_URI.getBytes(StandardCharsets.UTF_8)));

        var saved = activities.downloadAndSave(magnetContent(), movie);

        assertThat(saved.link()).isEqualTo(MAGNET_URI);
        assertThat(saved.path()).isNull();
        assertThat(listSavedFiles()).isEmpty();
    }

    @Test
    void downloadAndSave_torrentEntry_writesFileAndReturnsPath() {
        when(gateway.download(any(DownloadableContentInfo.class)))
                .thenReturn(new FileContent("Terminator.2.1991.BDRip.torrent", "fake".getBytes(StandardCharsets.UTF_8)));

        var saved = activities.downloadAndSave(torrentContent(), movie);

        assertThat(saved.path()).isEqualTo(torrFolder.resolve("kinopoisk-t100.torrent").toString());
        assertThat(saved.link()).isNull();
        assertThat(listSavedFiles()).containsExactly(torrFolder.resolve("kinopoisk-t100.torrent"));
    }

    @Test
    void publishContentSelected_forwardsLinkIntoEvent() {
        activities.publishContentSelected(movie, SavedContent.ofLink(MAGNET_URI));

        var event = capturedEvent();
        assertThat(event.movieItem()).isEqualTo(movie);
        assertThat(event.torrFilename()).isNull();
        assertThat(event.link()).isEqualTo(MAGNET_URI);
    }

    @Test
    void publishContentSelected_forwardsFilePathIntoEvent() {
        activities.publishContentSelected(movie, SavedContent.ofFile("/tmp/kinopoisk-t100.torrent"));

        var event = capturedEvent();
        assertThat(event.movieItem()).isEqualTo(movie);
        assertThat(event.torrFilename()).isEqualTo("/tmp/kinopoisk-t100.torrent");
        assertThat(event.link()).isNull();
    }

    private DownloadableContentInfo magnetContent() {
        return DownloadableContentInfo.builder()
                .guid("g1")
                .title("Terminator 2")
                .magnet(MAGNET_URI)
                .size(1024L)
                .build();
    }

    private DownloadableContentInfo torrentContent() {
        return DownloadableContentInfo.builder()
                .guid("g2")
                .title("Terminator 2")
                .link("http://jacred.example.com/api/v1.0/torrents/get?id=42")
                .size(1024L)
                .build();
    }

    private ContentSelectedForDownload capturedEvent() {
        var captor = ArgumentCaptor.forClass(ContentSelectedForDownload.class);
        verify(eventPublisher).publishEvent(captor.capture());
        return captor.getValue();
    }

    private List<Path> listSavedFiles() {
        try (var files = Files.list(torrFolder)) {
            return files.sorted().toList();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to list " + torrFolder, e);
        }
    }
}
