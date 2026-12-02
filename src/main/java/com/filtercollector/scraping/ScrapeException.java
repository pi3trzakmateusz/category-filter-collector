package com.filtercollector.scraping;

public class ScrapeException extends RuntimeException {

    private final ScrapeOutcome outcome;
    private final Integer httpStatus;

    public ScrapeException(ScrapeOutcome outcome, String message, Integer httpStatus, Throwable cause) {
        super(message, cause);
        if (outcome == null || outcome == ScrapeOutcome.SUCCESS) {
            throw new IllegalArgumentException("A scrape failure needs a failure outcome, got " + outcome);
        }
        this.outcome = outcome;
        this.httpStatus = httpStatus;
    }

    public ScrapeException(ScrapeOutcome outcome, String message) {
        this(outcome, message, null, null);
    }

    public static ScrapeException unrecognisedStructure(String message) {
        return new ScrapeException(ScrapeOutcome.UNRECOGNISED_STRUCTURE, message);
    }

    public ScrapeOutcome outcome() {
        return outcome;
    }

    public Integer httpStatus() {
        return httpStatus;
    }
}
