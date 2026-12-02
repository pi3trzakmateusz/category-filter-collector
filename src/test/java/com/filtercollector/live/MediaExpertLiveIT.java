package com.filtercollector.live;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;

import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.scraping.mediaexpert.MediaExpertAdapter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Tag("live")
class MediaExpertLiveIT {

    private static final Logger log = LoggerFactory.getLogger(MediaExpertLiveIT.class);

    @Test
    void realHobCategoryIsBlockedOrYieldsFilters() {
        MediaExpertAdapter adapter = new MediaExpertAdapter(LiveSites.fetcherFor("www.mediaexpert.pl"));
        URI category = URI.create("https://www.mediaexpert.pl/agd-do-zabudowy/plyty-do-zabudowy");

        try {
            List<ExtractedFilter> filters = adapter.scrape(category).filters();
            log.info("Live Media Expert outcome: SUCCESS with {} filters from {}", filters.size(), category);
            assertThat(filters).isNotEmpty();
        } catch (ScrapeException e) {
            log.info("Live Media Expert outcome: {} httpStatus={} message=\"{}\" for {}",
                    e.outcome(), e.httpStatus(), e.getMessage(), category);
            assertThat(e.outcome()).isEqualTo(ScrapeOutcome.BLOCKED);
        }
    }
}
