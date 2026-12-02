package com.filtercollector.collection;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.ScrapeTarget;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.RetailerAdapters;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.scraping.ScrapedCategory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ScrapeService {

    private static final Logger log = LoggerFactory.getLogger(ScrapeService.class);

    private static final int MAX_MESSAGE_LENGTH = 1000;

    private final CategoryRepository categories;
    private final RetailerAdapters adapters;
    private final SnapshotWriter writer;
    private final ScrapeLocks locks;
    private final Clock clock;

    public ScrapeService(CategoryRepository categories, RetailerAdapters adapters, SnapshotWriter writer,
                         ScrapeLocks locks, Clock clock) {
        this.categories = categories;
        this.adapters = adapters;
        this.writer = writer;
        this.locks = locks;
        this.clock = clock;
    }

    public ScrapeEntity scrape(long categoryId, TriggerType trigger) {
        if (!locks.tryAcquire(categoryId)) {
            throw new ScrapeInProgressException(categoryId);
        }
        try {
            ScrapeTarget target = categories.findScrapeTarget(categoryId)
                    .orElseThrow(() -> new IllegalArgumentException("Unknown category " + categoryId));
            if (!target.active()) {
                throw new IllegalStateException("Category " + categoryId + " is no longer configured");
            }
            return attempt(target, trigger);
        } finally {
            locks.release(categoryId);
        }
    }

    private ScrapeEntity attempt(ScrapeTarget target, TriggerType trigger) {
        Instant startedAt = now();
        long startNanos = System.nanoTime();
        URI pageUrl = null;
        ScrapeEntity recorded;
        try {
            ScrapedCategory scraped = adapters.get(target.retailer()).scrape(URI.create(target.url()));
            pageUrl = scraped.pageUrl();
            recorded = writer.saveSuccess(target.categoryId(), trigger, startedAt, finishedAt(startedAt),
                    scraped.filters());
        } catch (ScrapeException e) {
            recorded = writer.saveFailure(target.categoryId(), trigger, startedAt, finishedAt(startedAt),
                    e.outcome(), e.httpStatus(), boundedMessage(e.getMessage()));
        } catch (RuntimeException e) {
            log.error("Unexpected failure while scraping category {} ({})", target.categoryId(), target.url(), e);
            recorded = writer.saveFailure(target.categoryId(), trigger, startedAt, finishedAt(startedAt),
                    ScrapeOutcome.INTERNAL_ERROR, null,
                    "Unexpected " + e.getClass().getSimpleName() + "; see the application log");
        }
        logAttempt(target, trigger, recorded, Duration.ofNanos(System.nanoTime() - startNanos), pageUrl);
        return recorded;
    }

    private Instant finishedAt(Instant startedAt) {
        Instant now = now();
        return now.isBefore(startedAt) ? startedAt : now;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static void logAttempt(ScrapeTarget target, TriggerType trigger, ScrapeEntity scrape, Duration duration,
                                   URI pageUrl) {
        if (scrape.getOutcome() == ScrapeOutcome.SUCCESS) {
            boolean redirected = pageUrl != null && !pageUrl.toString().equals(target.url());
            log.info("Scrape attempt categoryId={} host={} trigger={} outcome={} filters={} durationMs={} "
                            + "scrapeId={}{}",
                    target.categoryId(), target.host(), trigger, scrape.getOutcome(), scrape.getFilterCount(),
                    duration.toMillis(), scrape.getId(), redirected ? " finalUrl=" + pageUrl : "");
        } else {
            log.warn("Scrape attempt categoryId={} host={} trigger={} outcome={} httpStatus={} durationMs={} "
                            + "scrapeId={} message=\"{}\"",
                    target.categoryId(), target.host(), trigger, scrape.getOutcome(), scrape.getHttpStatus(),
                    duration.toMillis(), scrape.getId(), scrape.getMessage());
        }
    }

    static String boundedMessage(String message) {
        if (message == null) {
            return null;
        }
        String singleLine = message.replaceAll("\\p{Cntrl}", " ");
        if (singleLine.codePointCount(0, singleLine.length()) <= MAX_MESSAGE_LENGTH) {
            return singleLine;
        }
        int end = singleLine.offsetByCodePoints(0, MAX_MESSAGE_LENGTH - 1);
        return singleLine.substring(0, end) + "…";
    }
}
