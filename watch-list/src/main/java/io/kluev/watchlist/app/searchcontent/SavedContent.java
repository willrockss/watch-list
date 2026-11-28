package io.kluev.watchlist.app.searchcontent;

import io.kluev.watchlist.app.FileContent;
import org.springframework.util.Assert;

import java.nio.charset.StandardCharsets;

/**
 * Result of persisting a user-selected downloadable content: either a path to a saved
 * {@code .torrent} file ({@code link == null}) or a raw magnet URI that is passed further
 * as is ({@code path == null}).
 */
public record SavedContent(String path, String link) {

    public SavedContent {
        Assert.isTrue((path == null) ^ (link == null),
                () -> "Exactly one of path or link must be set, but got path=" + path + " and link=" + link);
    }

    public static SavedContent ofFile(String path) {
        return new SavedContent(path, null);
    }

    public static SavedContent ofLink(String link) {
        return new SavedContent(null, link);
    }

    /**
     * Magnet-only entries are produced as {@code <title>.magnet} files whose content is the
     * raw {@code magnet:?xt=...} URI (see JacRed/Prowlarr gateways).
     */
    public static boolean isMagnet(FileContent content) {
        return content.filename().endsWith(".magnet")
                || new String(content.bytes(), StandardCharsets.UTF_8).startsWith("magnet:?");
    }
}
