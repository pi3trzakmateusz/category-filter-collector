package com.filtercollector.scraping;

import java.net.URI;

public interface RetailerAdapter {

    String retailerId();

    ScrapedCategory scrape(URI categoryUrl);
}
