package io.kluev.watchlist.app.searchcontent;

import io.kluev.watchlist.app.chat.ChatGateway;
import io.kluev.watchlist.app.chat.ChatMessageResponse;
import io.kluev.watchlist.app.DownloadableContentInfo;
import io.kluev.watchlist.app.FileContent;
import io.kluev.watchlist.app.DownloadableContentGateway;
import io.kluev.watchlist.app.event.ContentSelectedForDownload;
import io.kluev.watchlist.common.utils.NumberUtils;
import io.kluev.watchlist.domain.MovieItem;
import io.kluev.watchlist.domain.event.MovieEnlisted;
import io.kluev.watchlist.infra.config.props.SearchContentProperties;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.FileUtils;
import org.jetbrains.annotations.NotNull;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

@Slf4j
@SuppressWarnings("unused")
@RequiredArgsConstructor
public class SearchContentHandler {

    public static int OK_FOUND_SIZE_THRESHOLD = 3;

    private final SearchContentProperties properties;
    private final DownloadableContentGateway downloadableContentGateway;
    private final ChatGateway chatGateway;
    private final ApplicationEventPublisher eventPublisher;

    // TODO move to storage
    private final Map<UUID, SearchContentSaga> sagaById = new ConcurrentHashMap<>();

    @Async
    @EventListener(MovieEnlisted.class)
    public void handle(MovieEnlisted event) {
        var saga = SearchContentSaga.create(event.movie());
        sagaById.put(saga.getSagaId(), saga);

        var year = event.movie().getYear();
        var possibleYear = Set.of(String.valueOf(year), String.valueOf(year - 1), String.valueOf(year + 1));

        var found = findDownloadableContent(event.movie(), it -> {
            var title = it.getTitle();
            return !title.contains("DVD9") && possibleYear.stream().anyMatch(title::contains);
        });
        var top10HighQuality = found
                .stream()
                // TODO Add proper filter, sorter based on strategy
                .distinct()
                .sorted(Comparator.comparing(DownloadableContentInfo::getSize).reversed())
                .limit(10)
                .toList();

        saga.setFound(top10HighQuality);
        chatGateway.sendSelectContentRequest(saga.getSagaId(), top10HighQuality);
    }

    private @NonNull List<DownloadableContentInfo> findDownloadableContent(MovieItem item, @NonNull Predicate<DownloadableContentInfo> filter) {
        var foundByFullTitle = downloadableContentGateway.query(item.getFullTitle(), filter);
        if (isResultConsideredOk(foundByFullTitle)) {
            return foundByFullTitle;
        }

        List<DownloadableContentInfo> foundByForeignTitle = List.of();
        if (item.hasForeignTitle()) {
            foundByForeignTitle = downloadableContentGateway.query("%s %s".formatted(item.getTitle(), item.getForeignTitle()), filter);
            if (isResultConsideredOk(foundByForeignTitle)) {
                return combine(foundByFullTitle, foundByForeignTitle);
            }
        }
        return combine(foundByFullTitle, foundByForeignTitle, downloadableContentGateway.query(item.getTitle(), filter));
    }

    // TODO Use Specification instead
    private boolean isResultConsideredOk(List<DownloadableContentInfo> result) {
        return result.size() > OK_FOUND_SIZE_THRESHOLD;
    }

    // TODO use Composite collection
    @SafeVarargs
    private List<DownloadableContentInfo> combine(@NotNull Collection<DownloadableContentInfo>... results) {
        var res = new ArrayList<DownloadableContentInfo>(results.length);
        for (Collection<DownloadableContentInfo> result : results) {
            res.addAll(result);
        }
        return res;
    }

    @Async
    @EventListener(ChatMessageResponse.class)
    public void handleResponse(ChatMessageResponse rawResponse) {
        var resp = SearchContentSagaResponse.parseOrNull(rawResponse);
        if (resp == null) {
            log.debug("Unable to parse response {}. Ignore", rawResponse);
            return;
        }

        var saga = sagaById.get(resp.sagaId());
        if (saga == null) {
            log.error("Unable to find saga by id {}. Ignore", resp.sagaId());
            return;
        }

        var selectedContent = findSelectedDownloadableContentInfoOrNull(saga, resp);
        var torrFileContent = downloadableContentGateway.download(selectedContent);
        var saved = save(torrFileContent, saga);
        if (saved.link() != null) {
            chatGateway.sendMessage(rawResponse.chatId(), "`%s` будет скачан по magnet-ссылке", saga.getMovieItem().getTitle());
        } else {
            chatGateway.sendMessage(rawResponse.chatId(), "`file://%s` был успешно скачан", saved.path().replace("torrent", "tt"));
        }
        eventPublisher.publishEvent(new ContentSelectedForDownload(saga.getMovieItem(), saved.path(), saved.link()));
    }

    private DownloadableContentInfo findSelectedDownloadableContentInfoOrNull(
            SearchContentSaga saga,
            SearchContentSagaResponse resp
    ) {
        // TODO check for null
        var selectedIndex = NumberUtils.parseOrNull(resp.selectedContent()) - 1;
        if (selectedIndex < 0 || selectedIndex >= saga.getFound().size()) {
            log.error("Invalid selected index {}. Found count {}. Ignore", selectedIndex, saga.getFound().size());
            return null;
        }
        return saga.getFound().get(selectedIndex);
    }

    @SneakyThrows
    private SavedContent save(FileContent torrFileContent, SearchContentSaga saga) {
        if (SavedContent.isMagnet(torrFileContent)) {
            var magnetUri = new String(torrFileContent.bytes(), StandardCharsets.UTF_8);
            log.info("Magnet link for {} is passed as is, no torrent file is saved", saga.getMovieItem().getTitle());
            return SavedContent.ofLink(magnetUri);
        }
        String filename = switch (properties.getTorrFilenameStrategy()) {
            case EXTERNAL_ID -> saga.getMovieItem().getExternalId() + ".torrent";
            case ESCAPED -> torrFileContent.filename();
        };
        var file = Path.of(properties.getTorrFolder(), filename).toFile();

        FileUtils.writeByteArrayToFile(file, torrFileContent.bytes());
        log.info("{} was created", file.getCanonicalFile());

        return SavedContent.ofFile(file.getAbsolutePath());
    }

    @Getter
    @RequiredArgsConstructor
    public static class SearchContentSaga {
        private final UUID sagaId;
        private final MovieItem movieItem;
        private final OffsetDateTime createdAt;

        @Setter
        private List<DownloadableContentInfo> found;

        private static SearchContentSaga create(MovieItem movieItem) {
            return new SearchContentSaga(UUID.randomUUID(), movieItem, OffsetDateTime.now() /* TODO use Clock*/);
        }
    }
}
