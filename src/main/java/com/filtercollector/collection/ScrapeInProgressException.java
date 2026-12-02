package com.filtercollector.collection;

public class ScrapeInProgressException extends RuntimeException {

    private final long categoryId;

    public ScrapeInProgressException(long categoryId) {
        super("A scrape of category " + categoryId + " is already running");
        this.categoryId = categoryId;
    }

    public long categoryId() {
        return categoryId;
    }
}
