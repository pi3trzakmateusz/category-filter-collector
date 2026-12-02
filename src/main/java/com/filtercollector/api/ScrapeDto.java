package com.filtercollector.api;

import java.time.Instant;

import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ScrapeOutcome;

public record ScrapeDto(long id, TriggerType trigger, ScrapeOutcome outcome, Instant startedAt, Instant finishedAt,
                        Integer httpStatus, String message, Integer filterCount) {

    static ScrapeDto from(ScrapeEntity scrape) {
        return new ScrapeDto(scrape.getId(), scrape.getTriggerType(), scrape.getOutcome(), scrape.getStartedAt(),
                scrape.getFinishedAt(), scrape.getHttpStatus(), scrape.getMessage(), scrape.getFilterCount());
    }
}
