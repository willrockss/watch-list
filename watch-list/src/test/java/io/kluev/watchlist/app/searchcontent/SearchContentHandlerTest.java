package io.kluev.watchlist.app.searchcontent;

import io.kluev.watchlist.app.DownloadableContentGateway;
import io.kluev.watchlist.app.DownloadableContentInfo;
import io.kluev.watchlist.app.FileContent;
import io.kluev.watchlist.app.chat.ChatGateway;
import io.kluev.watchlist.app.chat.ChatMessageResponse;
import io.kluev.watchlist.app.event.ContentSelectedForDownload;
import io.kluev.watchlist.domain.MovieItem;
import io.kluev.watchlist.domain.event.MovieEnlisted;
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
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SearchContentHandlerTest {

    private static final String MAGNET_URI = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Terminator.2";
    private static final byte[] TORR_BYTES = "fake torrent bytes".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path torrFolder;

    private final DownloadableContentGateway gateway = mock(DownloadableContentGateway.class);
    private final ChatGateway chatGateway = mock(ChatGateway.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

    private SearchContentHandler handler;

    @BeforeEach
    void setUp() {
        var properties = new SearchContentProperties();
        properties.setTorrFolder(torrFolder.toString());
        handler = new SearchContentHandler(properties, gateway, chatGateway, eventPublisher);
    }

    @Test
    void magnetEntry_noFileWritten_eventCarriesLinkOnly() {
        var movie = MovieItem.create("Терминатор 2", "Terminator 2", 1991, "kinopoisk-t100");
        var magnetContent = magnetContent();
        when(gateway.query(anyString(), any())).thenReturn(List.of(magnetContent));
        when(gateway.download(magnetContent))
                .thenReturn(new FileContent("Terminator_2.magnet", MAGNET_URI.getBytes(StandardCharsets.UTF_8)));

        handler.handle(new MovieEnlisted(movie, "user"));
        handler.handleResponse(responseFor(capturedSagaId(), 1));

        assertThat(listSavedFiles()).isEmpty();

        var event = capturedEvent();
        assertThat(event.movieItem()).isEqualTo(movie);
        assertThat(event.torrFilename()).isNull();
        assertThat(event.link()).isEqualTo(MAGNET_URI);

        assertThat(capturedChatMessage()).doesNotContain("file://");
    }

    @Test
    void magnetEntry_detectedByContentEvenWhenFilenameIsNotMagnet() {
        var movie = MovieItem.create("Терминатор 2", "Terminator 2", 1991, "kinopoisk-t101");
        var magnetContent = magnetContent();
        when(gateway.query(anyString(), any())).thenReturn(List.of(magnetContent));
        when(gateway.download(magnetContent))
                .thenReturn(new FileContent("Terminator_2.torrent", MAGNET_URI.getBytes(StandardCharsets.UTF_8)));

        handler.handle(new MovieEnlisted(movie, "user"));
        handler.handleResponse(responseFor(capturedSagaId(), 1));

        assertThat(listSavedFiles()).isEmpty();

        var event = capturedEvent();
        assertThat(event.torrFilename()).isNull();
        assertThat(event.link()).isEqualTo(MAGNET_URI);
    }

    @Test
    void torrentEntry_fileIsWritten_eventCarriesFilenameOnly() {
        var movie = MovieItem.create("Терминатор 2", "Terminator 2", 1991, "kinopoisk-t102");
        var torrentContent = DownloadableContentInfo.builder()
                .guid("g2")
                .title("Terminator 2")
                .link("http://jacred.example.com/api/v1.0/torrents/get?id=42")
                .size(1024L)
                .build();
        when(gateway.query(anyString(), any())).thenReturn(List.of(torrentContent));
        when(gateway.download(torrentContent))
                .thenReturn(new FileContent("Terminator.2.1991.BDRip.torrent", TORR_BYTES));

        handler.handle(new MovieEnlisted(movie, "user"));
        handler.handleResponse(responseFor(capturedSagaId(), 1));

        assertThat(listSavedFiles()).containsExactly(torrFolder.resolve("kinopoisk-t102.torrent"));

        var event = capturedEvent();
        assertThat(event.movieItem()).isEqualTo(movie);
        assertThat(event.torrFilename()).isEqualTo(torrFolder.resolve("kinopoisk-t102.torrent").toString());
        assertThat(event.link()).isNull();

        assertThat(capturedChatMessage()).contains("file://");
    }

    private DownloadableContentInfo magnetContent() {
        return DownloadableContentInfo.builder()
                .guid("g1")
                .title("Terminator 2")
                .magnet(MAGNET_URI)
                .size(1024L)
                .build();
    }

    private UUID capturedSagaId() {
        var captor = ArgumentCaptor.forClass(UUID.class);
        verify(chatGateway).sendSelectContentRequest(captor.capture(), anyList());
        return captor.getValue();
    }

    private ChatMessageResponse responseFor(UUID sagaId, int selectedIndex) {
        return new ChatMessageResponse(
                "msg-1",
                "chat-1",
                "searchContentSaga_%s_s_%d".formatted(sagaId, selectedIndex),
                "user");
    }

    private ContentSelectedForDownload capturedEvent() {
        var captor = ArgumentCaptor.forClass(ContentSelectedForDownload.class);
        verify(eventPublisher).publishEvent(captor.capture());
        return captor.getValue();
    }

    private String capturedChatMessage() {
        var templateCaptor = ArgumentCaptor.forClass(String.class);
        var argsCaptor = ArgumentCaptor.forClass(String[].class);
        verify(chatGateway).sendMessage(anyString(), templateCaptor.capture(), argsCaptor.capture());
        return templateCaptor.getValue() + " " + Arrays.toString(argsCaptor.getValue());
    }

    private List<Path> listSavedFiles() {
        try (var files = Files.list(torrFolder)) {
            return files.sorted().toList();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to list " + torrFolder, e);
        }
    }
}
