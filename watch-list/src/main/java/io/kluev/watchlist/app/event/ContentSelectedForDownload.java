package io.kluev.watchlist.app.event;

import io.kluev.watchlist.domain.MovieItem;

public record ContentSelectedForDownload(
        MovieItem movieItem,
        String torrFilename,
        String link
) {

    public ContentSelectedForDownload {
        if ((torrFilename == null) == (link == null)) {
            throw new IllegalArgumentException("Exactly one of torrFilename or link must be set, but got torrFilename="
                    + torrFilename + " and link=" + link);
        }
    }
}
