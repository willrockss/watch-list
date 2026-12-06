package io.kluev.watchlist.app.event;

import io.kluev.watchlist.domain.MovieItem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContentSelectedForDownloadTest {

    private static final MovieItem MOVIE = MovieItem.create("Movie A", "Movie A", 2024, "kinopoisk-t010");
    private static final String TORR_FILENAME = "/tmp/kinopoisk-t010.torrent";
    private static final String LINK = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Movie";

    /**
     * Mirrors the mapper configured by Spring Modulith's {@code JacksonEventSerializer} so the durable
     * event publication registry can serialize and deserialize the event.
     */
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
            .build();

    @Test
    void acceptsFileBasedSelection() {
        var event = new ContentSelectedForDownload(MOVIE, TORR_FILENAME, null);

        assertThat(event.movieItem()).isEqualTo(MOVIE);
        assertThat(event.torrFilename()).isEqualTo(TORR_FILENAME);
        assertThat(event.link()).isNull();
    }

    @Test
    void acceptsLinkBasedSelection() {
        var event = new ContentSelectedForDownload(MOVIE, null, LINK);

        assertThat(event.movieItem()).isEqualTo(MOVIE);
        assertThat(event.torrFilename()).isNull();
        assertThat(event.link()).isEqualTo(LINK);
    }

    @Test
    void rejectsWhenNeitherFilenameNorLinkIsSet() {
        assertThatThrownBy(() -> new ContentSelectedForDownload(MOVIE, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Exactly one of torrFilename or link");
    }

    @Test
    void rejectsWhenBothFilenameAndLinkAreSet() {
        assertThatThrownBy(() -> new ContentSelectedForDownload(MOVIE, TORR_FILENAME, LINK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Exactly one of torrFilename or link");
    }

    @Test
    void serializesAndDeserializesForDurablePublicationRegistry() {
        var event = new ContentSelectedForDownload(MOVIE, TORR_FILENAME, null);

        var json = MAPPER.writeValueAsString(event);
        var restored = MAPPER.readValue(json, ContentSelectedForDownload.class);

        assertThat(restored.torrFilename()).isEqualTo(TORR_FILENAME);
        assertThat(restored.link()).isNull();
        assertThat(restored.movieItem().getTitle()).isEqualTo(MOVIE.getTitle());
        assertThat(restored.movieItem().getYear()).isEqualTo(MOVIE.getYear());
        assertThat(restored.movieItem().getExternalId()).isEqualTo(MOVIE.getExternalId());
    }
}
