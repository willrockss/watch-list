package io.kluev.watchlist.infra.events;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Manages the Spring Modulith durable event publication registry.
 *
 * <p>Resubmits failed event publications that have been hanging for longer than the configured
 * age, and periodically deletes completed publications once they are old enough.
 */
@Component
public class EventOutboxJob {

    private final FailedEventPublications failedEvents;
    private final CompletedEventPublications completedEvents;
    private final Duration resubmitMinAge;
    private final Duration cleanupMinAge;

    public EventOutboxJob(
            FailedEventPublications failedEvents,
            CompletedEventPublications completedEvents,
            @Value("${outbox.retry.min-age:2m}") Duration resubmitMinAge,
            @Value("${outbox.cleanup.min-age:2m}") Duration cleanupMinAge
    ) {
        this.failedEvents = failedEvents;
        this.completedEvents = completedEvents;
        this.resubmitMinAge = resubmitMinAge;
        this.cleanupMinAge = cleanupMinAge;
    }

    /**
     * Resubmits events that have been left incomplete for longer than {@code outbox.retry.min-age}.
     */
    @Scheduled(fixedDelayString = "${outbox.retry.fixed-delay:15s}")
    public void retryFailedEvents() {
        failedEvents.resubmit(ResubmissionOptions.defaults().withMinAge(resubmitMinAge));
    }

    /**
     * Deletes completed events older than {@code outbox.cleanup.min-age}.
     * Runs at night according to {@code outbox.cleanup.cron} (default: 3 a.m. every day).
     */
    @Scheduled(cron = "${outbox.cleanup.cron:0 0 3 * * *}")
    public void cleanup() {
        completedEvents.deletePublicationsOlderThan(cleanupMinAge);
    }
}
