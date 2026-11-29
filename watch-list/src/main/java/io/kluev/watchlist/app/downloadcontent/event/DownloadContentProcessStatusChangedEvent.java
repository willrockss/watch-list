package io.kluev.watchlist.app.downloadcontent.event;

import io.kluev.watchlist.app.downloadcontent.ContentItemIdentity;
import io.kluev.watchlist.app.downloadcontent.DownloadContentProcessStatus;

/**
 * Published on every real {@link io.kluev.watchlist.app.downloadcontent.DownloadContentProcess}
 * status transition. Unlike the fine-grained enqueued/started/finished events it fires for each
 * transition (including PAUSED) and carries the resolved {@code contentPath} — non-null from the
 * first transition where the torrent metadata is known (e.g. ENQUEUED), null while still unknown —
 * so listeners can keep external state — e.g. the Google Sheets "File" column — in sync with the
 * process lifecycle and backfill it on later transitions if an earlier write was missed.
 */
public record DownloadContentProcessStatusChangedEvent(
        ContentItemIdentity identity,
        DownloadContentProcessStatus status,
        String contentPath
) {
}
