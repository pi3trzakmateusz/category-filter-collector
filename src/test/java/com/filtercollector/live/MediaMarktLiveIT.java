package com.filtercollector.live;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;

import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.mediamarkt.MediaMarktAdapter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Tag("live")
class MediaMarktLiveIT {

    private static final Logger log = LoggerFactory.getLogger(MediaMarktLiveIT.class);

    @Test
    void realCoffeeMachineCategoryYieldsFilters() {
        MediaMarktAdapter adapter = new MediaMarktAdapter(LiveSites.fetcherFor("mediamarkt.pl"));
        URI category = URI.create("https://mediamarkt.pl/pl/category/ekspresy-cisnieniowe-25687.html");

        List<ExtractedFilter> filters;
        try {
            filters = adapter.scrape(category).filters();
        } catch (ScrapeException e) {
            log.info("Live MediaMarkt outcome: {} httpStatus={} message=\"{}\" for {}",
                    e.outcome(), e.httpStatus(), e.getMessage(), category);
            throw e;
        }
        log.info("Live MediaMarkt outcome: SUCCESS with {} filters from {}: {}", filters.size(), category,
                filters.stream().map(ExtractedFilter::name).toList());

        assertThat(filters).isNotEmpty();
        assertThat(filters).extracting(ExtractedFilter::name).doesNotContain("Kategoria");
    }
}
