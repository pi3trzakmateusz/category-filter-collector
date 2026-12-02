package com.filtercollector.scraping;

public enum ScrapeOutcome {
    SUCCESS,
    BLOCKED,
    NOT_FOUND,
    NOT_A_LISTING_PAGE,
    UNRECOGNISED_STRUCTURE,
    HTTP_ERROR,
    NETWORK_ERROR,
    REDIRECT_REJECTED,
    RESPONSE_TOO_LARGE,
    INTERNAL_ERROR
}
