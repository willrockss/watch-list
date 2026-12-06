package io.kluev.watchlist.infra.googlesheet;

import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.model.*;
import io.kluev.watchlist.app.downloadcontent.event.ContentItemDownloadFinishedEvent;
import io.kluev.watchlist.app.downloadcontent.event.ContentItemDownloadStartedEvent;
import io.kluev.watchlist.app.downloadcontent.event.ContentItemEnqueuedEvent;
import io.kluev.watchlist.app.downloadcontent.event.DownloadContentProcessStatusChangedEvent;
import io.kluev.watchlist.domain.MovieItem;
import io.kluev.watchlist.domain.MovieRepository;
import io.kluev.watchlist.infra.config.props.GoogleSheetProperties;
import jakarta.annotation.Nullable;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.Assert;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;

@Slf4j
public class GoogleSheetsWatchListRepository implements MovieRepository {
    public static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final String TO_WATCH_READ_RANGE = "'Посмотреть'!A2:N22"; // TODO read from properties

    private final Sheets service;
    private final GoogleSheetProperties properties;
    private final RetryTemplate retryTemplate;

    private final String toWatchInsertRange;

    private final Map<String, Integer> sheetIdByName = new HashMap<>();

    public GoogleSheetsWatchListRepository(Sheets service, GoogleSheetProperties properties, RetryTemplate retryTemplate) {
        this.service = service;
        this.properties = properties;
        this.retryTemplate = retryTemplate;
        this.toWatchInsertRange = calculateToWatchInsertRange();
    }

    private String calculateToWatchInsertRange() {
        var toWatchProps = properties.getMoviesToWatch();
        var headerRange = toWatchProps.getHeaderRange();
        return headerRange.getSheetName() + "!A2:A2";
    }

    @SneakyThrows
    @Override
    public void enlist(MovieItem movieItem) {
        var preComment = "";
        service.spreadsheets().values().append(
                        properties.getSpreadsheetId(),
                        toWatchInsertRange,
                        new ValueRange()
                                .setValues(List.of(List.of(
                                        movieItem.getFullTitle(), "", preComment, "", "", "", "", "", "", movieItem.getExternalId()
                                )))
                                .setMajorDimension("ROWS")
                )
                .setValueInputOption("USER_ENTERED")
                .execute();
    }

    @Override
    public List<MovieItem> getMoviesReadyToWatch() {
        final List<List<Object>> toWatchMoviesRows;
        try {
            toWatchMoviesRows = findToWatchMoviesRows();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to fetch rows from " + properties.getSpreadsheetId() + " range " + TO_WATCH_READ_RANGE, e);
        }
        return toWatchMoviesRows.stream()
                .map(this::mapToMovieItemOrNull)
                .filter(Objects::nonNull)
                .filter(MovieItem::isReady)
                .toList();
    }

    @Override
    public List<MovieItem> getWatchList() {
        final List<List<Object>> toWatchMoviesRows;
        try {
            toWatchMoviesRows = findToWatchMoviesRows();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to fetch rows from " + properties.getSpreadsheetId() + " range " + TO_WATCH_READ_RANGE, e);
        }
        return toWatchMoviesRows.stream()
                .map(this::mapToMovieItemOrNull)
                .filter(Objects::nonNull)
                .toList();
    }

    private @NotNull List<List<Object>> findToWatchMoviesRows() throws IOException {
        return retryTemplate.execute(_ -> {
            var result = service.spreadsheets().values().get(properties.getSpreadsheetId(), TO_WATCH_READ_RANGE).execute();
            var values = result.getValues();
            return values == null ? List.of() : values;
        });
    }

    private @Nullable MovieItem mapToMovieItemOrNull(List<Object> row) {
        return new MovieItemRowMapper(row).toMovieItemOrNull();
    }

    @SneakyThrows
    public void enlistWatched(MovieItem movieItem, LocalDate watchedAt) {
        var fullTitle = movieItem.getFullTitle();
        var postComment = "";
        var kinopoiskId = movieItem.getExternalId();
        var rowData = IntStream
                .rangeClosed(0, 9) // TODO Make column indexes configurable
                .mapToObj(i -> switch (i) {
                    case 0 -> new CellData().setUserEnteredValue(new ExtendedValue().setStringValue(fullTitle));
                    case 1 -> new CellData().setUserEnteredValue(new ExtendedValue().setStringValue(
                            Objects.requireNonNullElse(watchedAt, LocalDate.now())
                                    .format(DATE_FORMATTER)
                    ))
                            .setUserEnteredFormat(getDateStrCellFormat());
                    case 5 -> new CellData().setUserEnteredValue(new ExtendedValue().setStringValue(postComment));
                    case 9 -> new CellData().setUserEnteredValue(new ExtendedValue().setNumberValue(
                            Double.parseDouble(kinopoiskId)
                    ));
                    default -> new CellData();
                })
                .toList();
        var watchedSheetId = getSheetIdByName("Просмотренные"); // TODO Make sheet name configurable
        BatchUpdateSpreadsheetRequest request = new BatchUpdateSpreadsheetRequest();
        request.setRequests(List.of(
                new Request()
                        .setInsertDimension(new InsertDimensionRequest()
                                .setRange(new DimensionRange()
                                        .setSheetId(watchedSheetId)
                                        .setDimension("ROWS")
                                        .setStartIndex(1)  // Insert one empty row at the beginning
                                        .setEndIndex(2))
                        ),
                new Request()
                        .setUpdateCells(
                                new UpdateCellsRequest()
                                        .setStart(new GridCoordinate()
                                                .setSheetId(watchedSheetId)
                                                .setRowIndex(1)  // Insert at the beginning
                                                .setColumnIndex(0))
                                        .setRows(List.of(
                                                new RowData().setValues(rowData)
                                        ))
                                        .setFields("*")
                        )
        ));
        service.spreadsheets().batchUpdate(properties.getSpreadsheetId(), request).execute();

    }

    @SneakyThrows
    @Override
    public void markWatched(String kinopoiskId, LocalDate watchedAt) {
        var watchedMovieRowIndex = findRowIndexByItemKinopoiskIdOrNull(kinopoiskId);
        if (watchedMovieRowIndex == null) {
            throw new IllegalArgumentException("Movie with id " + kinopoiskId + " not found");
        }

        BatchUpdateSpreadsheetRequest request = new BatchUpdateSpreadsheetRequest();
        request.setRequests(List.of(
                new Request()
                        .setInsertDimension(new InsertDimensionRequest()
                                .setRange(new DimensionRange()
                                        .setSheetId(getSheetIdByName("Просмотренные"))  // TODO Make sheet name configurable
                                        .setDimension("ROWS")
                                        .setStartIndex(1)  // Insert one empty row at the beginning
                                        .setEndIndex(2))
                        ),
                new Request()
                        .setCutPaste(
                                new CutPasteRequest()
                                        .setSource(
                                                new GridRange()
                                                        .setSheetId(getSheetIdByName("Посмотреть"))  // TODO Make sheet name configurable
                                                        .setStartRowIndex(watchedMovieRowIndex)
                                                        .setEndRowIndex(watchedMovieRowIndex + 1)
                                        )
                                        .setDestination(
                                                new GridCoordinate()
                                                        .setSheetId(getSheetIdByName("Просмотренные"))  // TODO Make sheet name configurable
                                                        .setRowIndex(1)
                                        )


                        ),
                new Request()
                        .setUpdateCells(
                                new UpdateCellsRequest()
                                        .setStart(new GridCoordinate()
                                                .setSheetId(getSheetIdByName("Просмотренные"))  // TODO Make sheet name configurable
                                                .setRowIndex(1)  // Insert at the beginning
                                                .setColumnIndex(1)) // TODO make "Дата просмотра" column index configurable
                                        .setRows(List.of(
                                                new RowData().setValues(List.of(
                                                        new CellData()
                                                                .setUserEnteredValue(new ExtendedValue().setStringValue(
                                                                    watchedAt.format(DATE_FORMATTER)
                                                                ))
                                                                .setUserEnteredFormat(getDateStrCellFormat())

                                                ))
                                        ))
                                        .setFields("*")
                        ),
                new Request()
                        .setDeleteDimension(new DeleteDimensionRequest().setRange(
                                new DimensionRange()
                                        .setSheetId(getSheetIdByName("Посмотреть"))
                                        .setDimension("ROWS")
                                        .setStartIndex(watchedMovieRowIndex)
                                        .setEndIndex(watchedMovieRowIndex + 1))
                        )
        ));

        var resp = service.spreadsheets().batchUpdate(properties.getSpreadsheetId(), request).execute();
        log.info("Mark {} as watched with result {}", kinopoiskId, resp);
    }

    /**
     * Keeps the sheet in sync with the {@link io.kluev.watchlist.app.downloadcontent.DownloadContentProcess}
     * lifecycle. Fired on every real status transition, so the row is (re)written at each one —
     * "ENQUEUED" at enqueue, "DOWNLOADING" at start, "READY" at finish — with the resolved "File"
     * path whenever it is known. A missed or failed write at one transition is healed by the next
     * one. A path that is not (yet) known rewrites only the status and keeps the existing "File"
     * cell as is. A failed write is logged and swallowed: it must not kill the coordinator's tick,
     * and the next transition re-syncs the row anyway.
     */
    @Async
    @TransactionalEventListener
    public void onDownloadProcessStatusChanged(DownloadContentProcessStatusChangedEvent event) {
        var sheetStatus = switch (event.status()) {
            case INITIAL, PAUSED -> "ENQUEUED";
            case PROCESSING -> "DOWNLOADING";
            case FINISHED -> "READY";
            case ERROR -> "ERROR";
        };
        try {
            var itemIndex = findRowIndexByItemKinopoiskId(event.identity().value())
                    .orElse(null);
            if (itemIndex == null) {
                log.error("Unable to find row by {}. Do nothing", event.identity());
                return;
            }
            updateStatusAndContentPath(itemIndex, sheetStatus, event.contentPath());
        } catch (IOException e) {
            log.error("Unable to update sheet status {} for {}", sheetStatus, event.identity(), e);
        }
    }

    @Deprecated
    public void markAsEnqueued(ContentItemEnqueuedEvent event) throws IOException {
        var itemIndex = findRowIndexByItemKinopoiskIdOrNull(event.identity().value());
        if (itemIndex == null) {
            log.error("Unable to find row by {}. Do nothing", event.identity());
            return;
        }
        updateStatus(itemIndex, "ENQUEUED");
    }

    @Deprecated
    public void markAsStarted(ContentItemDownloadStartedEvent event) throws IOException {
        var itemIndex = findRowIndexByItemKinopoiskIdOrNull(event.identity().value());
        if (itemIndex == null) {
            log.error("Unable to find row by {}. Do nothing", event.identity());
            return;
        }
        updateStatusAndContentPath(itemIndex, "DOWNLOADING", event.contentPath());
    }

    @Deprecated
    public void markAsFinished(ContentItemDownloadFinishedEvent event) throws IOException {
        var itemIndex = findRowIndexByItemKinopoiskIdOrNull(event.identity().value());
        if (itemIndex == null) {
            log.error("Unable to find row by {}. Do nothing", event.identity());
            return;
        }
        updateStatus(itemIndex, "READY");
    }

    /**
     * First we need to find raw by identifier (kinopoisk id for now)
     * Since there is no direct way to do so in Google Sheets API v4 we just read first 20 rows and
     * try to find among them.
     * @return row index. 0 is the first row
     */
    @Deprecated
    private Integer findRowIndexByItemKinopoiskIdOrNull(@NotNull String kinopoiskId) {
        Assert.notNull(kinopoiskId, "kinopoiskId cannot be null");

        var range = "'Посмотреть'!J2:J22"; // TODO read from properties
        try {
            var result = service.spreadsheets().values().get(properties.getSpreadsheetId(), range).execute();
            var values = result.getValues();
            if (values == null) {
                return null;
            }
            for(int i = 0; i < values.size(); i++) {
                List<Object> row = values.get(i);
                if (row.isEmpty()) {
                    continue;
                }
                if (kinopoiskId.equals(row.getFirst())) {
                    return i + 1; // TODO read from properties
                }
            }
        } catch (IOException e) {
            log.error(
                    "Unable to fetch first 20 rows from {}, range {}. Error: {}",
                    properties.getSpreadsheetId(),
                    range,
                    e.toString()
            );
        }
        return null;
    }

    private Optional<Integer> findRowIndexByItemKinopoiskId(@NotNull String kinopoiskId) {
        Assert.notNull(kinopoiskId, "kinopoiskId cannot be null");

        var range = "'Посмотреть'!J2:J22"; // TODO read from properties
        try {
            var result = service.spreadsheets().values().get(properties.getSpreadsheetId(), range).execute();
            var values = result.getValues();
            if (values == null) {
                return Optional.empty();
            }
            for(int i = 0; i < values.size(); i++) {
                List<Object> row = values.get(i);
                if (row.isEmpty()) {
                    continue;
                }
                if (kinopoiskId.equals(row.getFirst())) {
                    return Optional.of(i + 1); // TODO read from properties
                }
            }
        } catch (IOException e) {
            var msg = "Unable to fetch first 20 rows from %s, range %s.".formatted(
                    properties.getSpreadsheetId(),
                    range
            );
            throw new RuntimeException(msg, e);
        }
        return Optional.empty();
    }

    private void updateStatus(int rowIndex, String status) throws IOException {
        var oneBasedRowNumber = rowIndex + 1;
        var statusRange = "Посмотреть!K" + oneBasedRowNumber + ":K" + oneBasedRowNumber; // TODO read from properties
        update(statusRange, List.of(status));
    }

    private void updateStatusAndContentPath(int rowIndex, String status, @Nullable String contentPath) throws IOException {
        if (contentPath == null) {
            // Path is not (yet) known — update only the status and keep the existing File cell as is.
            updateStatus(rowIndex, status);
            return;
        }
        var oneBasedRowNumber = rowIndex + 1;
        var range = "Посмотреть!K" + oneBasedRowNumber + ":L" + oneBasedRowNumber; // TODO read from properties
        update(range, List.of(status, contentPath));
    }

    private void update(String range, List<Object> values) throws IOException {
        var rawResponse = service.spreadsheets().values().update(
                properties.getSpreadsheetId(),
                range,
                new ValueRange()
                        .setValues(List.of(values))
                        .setMajorDimension("ROWS")

                        .setRange(range)
        )
        .setValueInputOption("USER_ENTERED")
                .execute();
        log.debug("Updated data: {}", rawResponse.getUpdatedData());
    }

    @SneakyThrows
    private Integer getSheetIdByName(@NotNull String sheetName) {
        if (sheetIdByName.isEmpty()) {
            Spreadsheet spreadsheet = service.spreadsheets().get(properties.getSpreadsheetId()).execute();
            for (Sheet sheet : spreadsheet.getSheets()) {
                var props = Objects.requireNonNull(sheet.getProperties(), () -> "Properties is null for " + sheet);
                sheetIdByName.put(props.getTitle(), props.getSheetId());
            }
        }
        return Objects.requireNonNull(sheetIdByName.get(sheetName), () -> "Sheet not found by " + sheetName);
    }

    private CellFormat getDateStrCellFormat() {
        var cellFormat = new CellFormat();
         cellFormat.setHorizontalAlignment("RIGHT");
        return cellFormat;
    }
}
