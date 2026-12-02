package com.filtercollector.persistence;

public record ScrapeTarget(long categoryId, String url, String host, String retailer, boolean active) {
}
