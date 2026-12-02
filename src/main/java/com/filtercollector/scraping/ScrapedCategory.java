package com.filtercollector.scraping;

import java.net.URI;
import java.util.List;
import java.util.Objects;

public record ScrapedCategory(URI pageUrl, List<ExtractedFilter> filters) {

    public ScrapedCategory {
        Objects.requireNonNull(pageUrl, "pageUrl");
        filters = List.copyOf(filters);
    }
}
