package com.filtercollector.live;

import java.time.Duration;
import java.util.List;

import com.filtercollector.scraping.http.HostThrottle;
import com.filtercollector.scraping.http.HttpFetcher;
import com.filtercollector.scraping.http.OutboundPolicy;

final class LiveSites {

    private LiveSites() {
    }

    static HttpFetcher fetcherFor(String host) {
        return new HttpFetcher(
                new HttpFetcher.Settings("category-filter-collector/1.0", Duration.ofSeconds(20), 10 * 1024 * 1024, 3,
                        Duration.ofSeconds(2), Duration.ofSeconds(30), 2),
                new OutboundPolicy(List.of(new OutboundPolicy.AllowedHost(host, false))),
                new HostThrottle(Duration.ofSeconds(2)));
    }
}
