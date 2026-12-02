package com.filtercollector.config;

import java.time.Clock;

import com.filtercollector.scraping.http.HostThrottle;
import com.filtercollector.scraping.http.HttpFetcher;
import com.filtercollector.scraping.http.OutboundPolicy;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(ScraperProperties.class)
public class AppConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    HttpFetcher httpFetcher(ScraperProperties properties) {
        ScraperProperties.Http http = properties.http();
        HttpFetcher.Settings settings = new HttpFetcher.Settings(
                http.userAgent(),
                http.timeout(),
                Math.toIntExact(http.maxBodySize().toBytes()),
                http.maxAttempts(),
                http.initialBackoff(),
                http.maxRetryAfter(),
                http.maxRedirects());
        OutboundPolicy policy = new OutboundPolicy(properties.hosts().stream()
                .map(host -> new OutboundPolicy.AllowedHost(host.host(), host.allowInsecure()))
                .toList());
        return new HttpFetcher(settings, policy, new HostThrottle(http.minDelayPerHost()));
    }
}
