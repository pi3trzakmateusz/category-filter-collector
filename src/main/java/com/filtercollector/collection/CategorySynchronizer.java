package com.filtercollector.collection;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.filtercollector.config.CategoryUrls;
import com.filtercollector.config.ScraperProperties;
import com.filtercollector.persistence.CategoryEntity;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.HostEntity;
import com.filtercollector.persistence.HostRepository;
import com.filtercollector.scraping.RetailerAdapters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class CategorySynchronizer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CategorySynchronizer.class);

    private record ConfiguredHost(String name, String retailer, List<String> categoryUrls) {
    }

    private final List<ConfiguredHost> configuredHosts;
    private final HostRepository hosts;
    private final CategoryRepository categories;
    private final Clock clock;

    public CategorySynchronizer(ScraperProperties properties, RetailerAdapters adapters,
                                HostRepository hosts, CategoryRepository categories, Clock clock) {
        this.configuredHosts = validate(properties, adapters);
        this.hosts = hosts;
        this.categories = categories;
        this.clock = clock;
    }

    private static List<ConfiguredHost> validate(ScraperProperties properties, RetailerAdapters adapters) {
        Set<String> hostNames = new HashSet<>();
        Set<String> urls = new HashSet<>();
        List<ConfiguredHost> configured = new ArrayList<>();
        for (ScraperProperties.HostEntry entry : properties.hosts()) {
            if (!hostNames.add(entry.host())) {
                throw new IllegalStateException("Host " + entry.host() + " is configured more than once");
            }
            if (!adapters.supports(entry.retailer())) {
                throw new IllegalStateException("Host %s references unknown retailer '%s'; known retailers: %s"
                        .formatted(entry.host(), entry.retailer(), adapters.retailerIds()));
            }
            List<String> categoryUrls = new ArrayList<>();
            for (String rawUrl : entry.categories()) {
                String url = normalise(rawUrl, entry);
                if (!urls.add(url)) {
                    throw new IllegalStateException("Category URL " + url + " is configured more than once");
                }
                categoryUrls.add(url);
            }
            configured.add(new ConfiguredHost(entry.host(), entry.retailer(), List.copyOf(categoryUrls)));
        }
        return List.copyOf(configured);
    }

    private static String normalise(String rawUrl, ScraperProperties.HostEntry entry) {
        try {
            return CategoryUrls.normalise(rawUrl, entry.host(), entry.allowInsecure());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid configuration of host " + entry.host() + ": " + e.getMessage(), e);
        }
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Instant now = clock.instant();
        Set<String> configuredUrls = new HashSet<>();
        for (ConfiguredHost configured : configuredHosts) {
            HostEntity host = hosts.findByName(configured.name())
                    .orElseGet(() -> hosts.save(new HostEntity(configured.name(), configured.retailer(), now)));
            host.assignRetailer(configured.retailer());
            for (String url : configured.categoryUrls()) {
                configuredUrls.add(url);
                categories.findByUrl(url).ifPresentOrElse(
                        CategoryEntity::activate,
                        () -> categories.save(new CategoryEntity(host, url, now)));
            }
        }
        List<CategoryEntity> removed = categories.findAll().stream()
                .filter(category -> category.isActive() && !configuredUrls.contains(category.getUrl()))
                .toList();
        removed.forEach(CategoryEntity::deactivate);
        log.info("Configuration synchronised: {} hosts, {} active categories, {} deactivated",
                configuredHosts.size(), configuredUrls.size(), removed.size());
    }
}
