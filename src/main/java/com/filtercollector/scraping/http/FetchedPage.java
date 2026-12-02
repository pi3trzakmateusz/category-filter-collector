package com.filtercollector.scraping.http;

import java.net.URI;

public record FetchedPage(URI finalUri, int status, String body) {

    @Override
    public String toString() {
        return "FetchedPage[finalUri=%s, status=%d, bodyLength=%d]".formatted(finalUri, status, body.length());
    }
}
