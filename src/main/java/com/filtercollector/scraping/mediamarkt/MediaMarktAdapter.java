package com.filtercollector.scraping.mediamarkt;

import java.net.URI;

import com.filtercollector.scraping.RetailerAdapter;
import com.filtercollector.scraping.ScrapedCategory;
import com.filtercollector.scraping.http.FetchedPage;
import com.filtercollector.scraping.http.HttpFetcher;
import org.springframework.stereotype.Component;

@Component
public class MediaMarktAdapter implements RetailerAdapter {

    public static final String RETAILER_ID = "mediamarkt";

    private final HttpFetcher fetcher;
    private final MediaMarktParser parser = new MediaMarktParser();

    public MediaMarktAdapter(HttpFetcher fetcher) {
        this.fetcher = fetcher;
    }

    @Override
    public String retailerId() {
        return RETAILER_ID;
    }

    @Override
    public ScrapedCategory scrape(URI categoryUrl) {
        FetchedPage page = fetcher.get(categoryUrl);
        return new ScrapedCategory(page.finalUri(), parser.parse(page.body()));
    }
}
