package io.kluev.watchlist.app.downloadcontent.event;

import io.kluev.watchlist.app.downloadcontent.ContentItemIdentity;

/**
 * Use {@link DownloadContentProcessStatusChangedEvent}
 */
@Deprecated
public record ContentItemEnqueuedEvent(
        ContentItemIdentity identity
) {
}
