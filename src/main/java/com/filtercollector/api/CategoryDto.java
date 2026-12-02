package com.filtercollector.api;

public record CategoryDto(long id, String host, String url, boolean active,
                          SnapshotSummaryDto latestSnapshot, ScrapeDto lastScrape) {
}
