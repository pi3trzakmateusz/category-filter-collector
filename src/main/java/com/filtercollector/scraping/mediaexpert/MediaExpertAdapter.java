package com.filtercollector.scraping.mediaexpert;

import java.net.URI;

import com.filtercollector.scraping.RetailerAdapter;
import com.filtercollector.scraping.ScrapedCategory;
import com.filtercollector.scraping.http.FetchedPage;
import com.filtercollector.scraping.http.HttpFetcher;
import org.springframework.stereotype.Component;

@Component
public class MediaExpertAdapter implements RetailerAdapter {

    public static final String RETAILER_ID = "mediaexpert";

    private final HttpFetcher fetcher;
    private final MediaExpertParser parser = new MediaExpertParser();

    public MediaExpertAdapter(HttpFetcher fetcher) {
        this.fetcher = fetcher;
    }

    @Override
    public String retailerId() {
        return RETAILER_ID;
    }

    @Override
    public ScrapedCategory scrape(URI categoryUrl) {
        FetchedPage page = fetcher.get(categoryUrl);
        String stateId = parser.stateId(page.body());
        FetchedPage state = fetcher.get(page.finalUri().resolve("/spark-state/" + stateId));
        return new ScrapedCategory(page.finalUri(), parser.parseState(state.body()));
    }
}
