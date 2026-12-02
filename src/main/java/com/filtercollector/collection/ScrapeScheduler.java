package com.filtercollector.collection;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import com.filtercollector.config.ScraperProperties;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.ScrapeRepository;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ScrapeOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ScrapeScheduler {

    private static final Logger log = LoggerFactory.getLogger(ScrapeScheduler.class);

    private final CategoryRepository categories;
    private final ScrapeRepository scrapes;
    private final ScrapeService scrapeService;
    private final Clock clock;
    private final ZoneId zone;

    public ScrapeScheduler(CategoryRepository categories, ScrapeRepository scrapes, ScrapeService scrapeService,
                           Clock clock, ScraperProperties properties) {
        this.categories = categories;
        this.scrapes = scrapes;
        this.scrapeService = scrapeService;
        this.clock = clock;
        this.zone = properties.schedule().zone();
    }

    @Scheduled(cron = "${scraper.schedule.cron}", zone = "${scraper.schedule.zone}")
    public void runDaily() {
        Instant startOfToday = LocalDate.now(clock.withZone(zone)).atStartOfDay(zone).toInstant();
        for (Long categoryId : categories.findActiveIds()) {
            try {
                if (scrapes.existsByCategoryIdAndOutcomeAndFinishedAtGreaterThanEqual(
                        categoryId, ScrapeOutcome.SUCCESS, startOfToday)) {
                    log.info("Skipping category {}: it already has a snapshot from today", categoryId);
                    continue;
                }
                scrapeService.scrape(categoryId, TriggerType.SCHEDULED);
            } catch (ScrapeInProgressException e) {
                log.info("Skipping category {}: {}", categoryId, e.getMessage());
            } catch (RuntimeException e) {
                log.error("Scheduled scrape of category {} failed", categoryId, e);
            }
        }
    }
}
