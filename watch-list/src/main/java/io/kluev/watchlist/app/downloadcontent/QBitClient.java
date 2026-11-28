package io.kluev.watchlist.app.downloadcontent;

import jakarta.annotation.Nullable;
import org.jetbrains.annotations.NotNull;
import org.springframework.util.unit.DataSize;

import java.time.Duration;


public interface QBitClient {
    EnqueuedTorr addTorrByFilePaused(String torrFilePath, ContentItemIdentity id);

    /**
     * Adds a torrent paused by a link: a {@code magnet:?xt=...} URI or an http(s) URL to a .torrent file.
     */
    EnqueuedTorr addTorrByLinkPaused(String link, ContentItemIdentity id);

    /**
     * Single {@code torrents/fetchMetadata} call: resolves a magnet link / http(s) torrent URL to its
     * metadata without adding the torrent to the download queue.
     *
     * @return the resolved metadata, or {@code null} while qBittorrent is still resolving (HTTP 202)
     */
    @Nullable
    TorrentMetadata fetchMetadataOnce(String link);

    /**
     * Polls {@link #fetchMetadataOnce(String)} until the metadata is resolved or the timeout elapses.
     *
     * @return the resolved metadata, or {@code null} on timeout
     */
    @Nullable
    TorrentMetadata fetchMetadata(String link, Duration timeout);

    @Nullable EnqueuedTorr findByIdTagOrNull(ContentItemIdentity id);
    void deleteWithContent(@NotNull EnqueuedTorr torr);
    void start(@NotNull EnqueuedTorr torr);
    boolean isAvailable();
    DataSize getFreeSpaceOnDisk();
}
