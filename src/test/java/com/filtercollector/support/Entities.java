package com.filtercollector.support;

import java.time.Instant;

import com.filtercollector.persistence.CategoryEntity;
import com.filtercollector.persistence.HostEntity;
import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ScrapeOutcome;

public final class Entities {

    private static final Instant CREATED = Instant.parse("2026-11-01T00:00:00Z");

    private Entities() {
    }

    public static CategoryEntity category(String host, String retailer, String url) {
        return new CategoryEntity(new HostEntity(host, retailer, CREATED), url, CREATED);
    }

    public static ScrapeEntity success(TriggerType trigger, Instant startedAt, Instant finishedAt, int filterCount) {
        return ScrapeEntity.success(category("mediamarkt.pl", "mediamarkt", "https://mediamarkt.pl/pl/category/x.html"),
                trigger, startedAt, finishedAt, filterCount);
    }

    public static ScrapeEntity failure(TriggerType trigger, Instant startedAt, Instant finishedAt, ScrapeOutcome outcome,
                                       Integer httpStatus, String message) {
        return ScrapeEntity.failure(category("mediamarkt.pl", "mediamarkt", "https://mediamarkt.pl/pl/category/x.html"),
                trigger, startedAt, finishedAt, outcome, httpStatus, message);
    }
}
