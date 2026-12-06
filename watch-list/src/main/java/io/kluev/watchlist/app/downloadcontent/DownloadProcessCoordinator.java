package io.kluev.watchlist.app.downloadcontent;

import io.kluev.watchlist.app.downloadcontent.event.ContentItemDownloadFinishedEvent;
import io.kluev.watchlist.app.downloadcontent.event.ContentItemDownloadStartedEvent;
import io.kluev.watchlist.app.downloadcontent.event.ContentItemEnqueuedEvent;
import io.kluev.watchlist.app.downloadcontent.event.DownloadContentProcessStatusChangedEvent;
import io.kluev.watchlist.app.event.ContentSelectedForDownload;
import io.kluev.watchlist.domain.MovieRepository;
import io.kluev.watchlist.infra.config.props.DownloadProperties;
import io.kluev.watchlist.infra.downloadcontent.DownloadContentProcessDao;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.unit.DataSize;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@RequiredArgsConstructor
public class DownloadProcessCoordinator {

    public static final long CACHE_TTL_MILLIS = TimeUnit.MINUTES.toMillis(15);

    private final DownloadContentProcessDao downloadContentProcessDao;
    private final QBitClient qBitClient;
    private final DownloadProperties downloadProperties;
    private final ApplicationEventPublisher eventPublisher;
    private final MovieRepository movieRepository;
    private final TransactionOperations tx;
    private final AtomicBoolean isRunning = new AtomicBoolean(false);

    private final List<DownloadContentProcess> activeProcessesCache = new ArrayList<>();
    private volatile boolean insufficientDiskSpace = false;
    private volatile boolean insufficientDiskSpaceLogPrinted = false;
    private volatile int readyToWatchMoviesCount = 0;
    private volatile boolean readyToWatchLogPrinted = false;
    private volatile long nextCacheUpdateAfterTimestampMillis = 0L;

    /**
     * Consumes the content-selection event as a <em>durable</em> event publication registered with the
     * Spring Modulith event publication registry.
     */
    @ApplicationModuleListener
    public void handle(ContentSelectedForDownload event) {
        log.info("Going to create download process for {}", event.movieItem());
        var process = DownloadContentProcess
                .builder()
                .contentItemIdentity(new ContentItemIdentity(event.movieItem().getExternalId()))
                .torrFilePath(event.torrFilename())
                .link(event.link())
                .build();

        downloadContentProcessDao.save(process);
        markCacheExpired();
        log.info("Created download process {} for {}", process, event.movieItem());
        tick();
    }

    @Scheduled(fixedDelayString = "${download.tick-delay:60s}")
    public void tick() {
        if (!isRunning.compareAndSet(false, true)) {
            log.debug("Already in progress. Exit");
            return;
        }
        try {
            processTick();
        } finally {
            isRunning.set(false);
        }
    }

    private void processTick() {
        log.debug("tick");

        if (!qBitClient.isAvailable()) {
            log.warn("QBit is not running. Do nothing");
            return;
        }

        refreshProcessesCacheIfRequired();

        if (activeProcessesCache.isEmpty()) {
            log.debug("No active download processes. Do nothing");
            return;
        }

        enqueueNewAsPaused();

        var process = activeProcessesCache.getFirst();
        var status = process.getStatus();
        switch (status) {
            case INITIAL -> {
                if (insufficientDiskSpace) {
                    if (!insufficientDiskSpaceLogPrinted) {
                        log.info("Not enough disk space to start {}. Keep it paused and retry later", process);
                        insufficientDiskSpaceLogPrinted = true;
                    }
                    return;
                }
                if (hasEnoughReadyToWatchMovies()) {
                    if (!readyToWatchLogPrinted) {
                        log.info("There are {} ready to watch movies. Do not start new download {}. Retry later",
                                readyToWatchMoviesCount, process);
                        readyToWatchLogPrinted = true;
                    }
                    return;
                }
                log.info("Enqueue and starting download process {}", process);
                var statusBefore = process.getStatus();
                process.enqueuePaused(qBitClient);
                process.start(qBitClient);
                tx.executeWithoutResult(_ -> {
                    downloadContentProcessDao.save(process);
                    publishStatusChanged(process, statusBefore);
                    eventPublisher.publishEvent(new ContentItemDownloadStartedEvent(
                            process.getContentItemIdentity(), process.getContentPath()
                    ));
                });
            }
            case PAUSED -> {
                if (insufficientDiskSpace) {
                    if (!insufficientDiskSpaceLogPrinted) {
                        log.info("Not enough disk space to start {}. Keep it paused and retry later", process);
                        insufficientDiskSpaceLogPrinted = true;
                    }
                    return;
                }
                if (hasEnoughReadyToWatchMovies()) {
                    if (!readyToWatchLogPrinted) {
                        log.info("There are {} ready to watch movies. Do not start download {}. Retry later",
                                readyToWatchMoviesCount, process);
                        readyToWatchLogPrinted = true;
                    }
                    return;
                }
                log.info("Start download process {}", process);
                var statusBefore = process.getStatus();
                process.start(qBitClient);
                tx.executeWithoutResult(_ -> {
                    downloadContentProcessDao.save(process);
                    publishStatusChanged(process, statusBefore);
                    eventPublisher.publishEvent(new ContentItemDownloadStartedEvent(
                            process.getContentItemIdentity(), process.getContentPath()
                    ));
                });
            }
            case PROCESSING -> {
                log.info("Handle processing process {}", process);
                var statusBefore = process.getStatus();
                var finished = process.checkFinished(qBitClient);
                if (finished) {
                    tx.executeWithoutResult(_ -> {
                        downloadContentProcessDao.save(process);
                        publishStatusChanged(process, statusBefore);
                        eventPublisher.publishEvent(new ContentItemDownloadFinishedEvent(process.getContentItemIdentity()));
                        markCacheExpired();
                    });
                }
            }
        }
    }

    private void enqueueNewAsPaused() {
        activeProcessesCache.stream().filter(DownloadContentProcess::hasInitialStatus).forEach(it -> {
            log.info("Enqueue {} into qBittorrent paused", it);
            var statusBefore = it.getStatus();
            it.enqueuePaused(qBitClient);
            tx.executeWithoutResult(_ -> {
                downloadContentProcessDao.save(it);
                publishStatusChanged(it, statusBefore);
                eventPublisher.publishEvent(new ContentItemEnqueuedEvent(it.getContentItemIdentity()));
            });
        });
    }

    /**
     * Publishes {@link DownloadContentProcessStatusChangedEvent} when the process actually changed
     * its status during the current tick. Lets listeners (e.g. the Google Sheets sync) follow the
     * whole process lifecycle, including transitions (PAUSED) that have no dedicated fine-grained
     * event, and carries the resolved content path for backfilling.
     */
    private void publishStatusChanged(DownloadContentProcess process, DownloadContentProcessStatus previousStatus) {
        if (process.getStatus() == previousStatus) {
            return;
        }
        eventPublisher.publishEvent(new DownloadContentProcessStatusChangedEvent(
                process.getContentItemIdentity(), process.getStatus(), process.getContentPath()));
    }

    private boolean hasEnoughReadyToWatchMovies() {
        return readyToWatchMoviesCount >= downloadProperties.getMaxReadyToWatch();
    }

    private boolean isInsufficientDiskSpace() {
        final DataSize freeSpace;
        try {
            freeSpace = qBitClient.getFreeSpaceOnDisk();
        } catch (RuntimeException e) {
            log.warn("Unable to query free disk space: {}. Fail-safe: do not start download", e.toString());
            return true;
        }
        if (freeSpace.toBytes() < downloadProperties.getMinFreeDiskSpace().toBytes()) {
            log.warn("Only {} free disk space remains while {} is required. Skip starting download",
                    freeSpace, downloadProperties.getMinFreeDiskSpace());
            return true;
        }
        return false;
    }

    private void refreshProcessesCacheIfRequired() {
        var needToReloadCache = nextCacheUpdateAfterTimestampMillis < System.currentTimeMillis();
        if (!needToReloadCache) {
            log.debug("Cache is ok. Do nothing");
            return;
        }

        nextCacheUpdateAfterTimestampMillis = System.currentTimeMillis() + CACHE_TTL_MILLIS;
        var wasEmpty = activeProcessesCache.isEmpty();

        activeProcessesCache.clear();
        activeProcessesCache.addAll(downloadContentProcessDao.getActive());
        activeProcessesCache.sort(Comparator.comparing(DownloadContentProcess::getCreatedAt));

        insufficientDiskSpace = isInsufficientDiskSpace();
        insufficientDiskSpaceLogPrinted = false;
        readyToWatchMoviesCount = movieRepository.getMoviesReadyToWatch().size();
        readyToWatchLogPrinted = false;

        if (!wasEmpty && !activeProcessesCache.isEmpty()) {
            log.info("Cache is reloaded. Current {}", activeProcessesCache);
        }
    }

    private void markCacheExpired() {
        nextCacheUpdateAfterTimestampMillis = 0L;
    }
}
