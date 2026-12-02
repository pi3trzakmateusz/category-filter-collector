package com.filtercollector.collection;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import com.filtercollector.config.ScraperProperties;
import com.filtercollector.persistence.CategoryEntity;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.HostRepository;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.RetailerAdapters;
import com.filtercollector.support.PersistenceIntegrationTest;
import com.filtercollector.support.TestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

@PersistenceIntegrationTest
class CategorySynchronizerIT {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);

    @Autowired
    private RetailerAdapters adapters;
    @Autowired
    private HostRepository hosts;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private SnapshotWriter writer;
    @Autowired
    private TransactionTemplate transactions;
    @Autowired
    private JdbcTemplate jdbc;

    private List<Long> activeBeforeTest;

    @BeforeEach
    void rememberActiveCategories() {
        activeBeforeTest = jdbc.queryForList("select id from category where active", Long.class);
    }

    @AfterEach
    void reactivateCategoriesThatWereActiveBefore() {
        jdbc.batchUpdate("update category set active = true where id = ? and not active",
                activeBeforeTest.stream().map(id -> new Object[] {id}).toList());
    }

    private static ScraperProperties config(ScraperProperties.HostEntry... entries) {
        return new ScraperProperties(new ScraperProperties.Schedule("-", ZoneId.of("Europe/Warsaw")),
                new ScraperProperties.Http("ua", Duration.ofSeconds(20), DataSize.ofMegabytes(10), 3, Duration.ofSeconds(2),
                        Duration.ofSeconds(30), 5, Duration.ofSeconds(2)),
                List.of(entries));
    }

    private void synchronise(ScraperProperties properties) {
        CategorySynchronizer synchronizer = new CategorySynchronizer(properties, adapters, hosts, categories, CLOCK);
        transactions.executeWithoutResult(status -> synchronizer.run(null));
    }

    @Test
    void configuredHostsAndNormalisedUrlsAreStoredAsActive() {
        String host = TestData.uniqueHost("sync");

        synchronise(config(new ScraperProperties.HostEntry(host.toUpperCase(), "mediamarkt", false,
                List.of("HTTPS://" + host.toUpperCase() + ":443/pl/category/A.html", "https://" + host + "/pl/category/b.html"))));

        assertThat(hosts.findByName(host)).hasValueSatisfying(entity -> assertThat(entity.getRetailer()).isEqualTo("mediamarkt"));
        assertThat(categories.findByUrl("https://" + host + "/pl/category/A.html")).hasValueSatisfying(c -> assertThat(c.isActive()).isTrue());
        assertThat(categories.findByUrl("https://" + host + "/pl/category/b.html")).hasValueSatisfying(c -> assertThat(c.isActive()).isTrue());
    }

    @Test
    void removedCategoryIsDeactivatedKeepsItsHistoryAndIsReactivatedWithTheSameId() {
        String host = TestData.uniqueHost("sync");
        String kept = "https://" + host + "/pl/category/kept.html";
        String removed = "https://" + host + "/pl/category/removed.html";
        synchronise(config(new ScraperProperties.HostEntry(host, "mediamarkt", false, List.of(kept, removed))));
        CategoryEntity removedCategory = categories.findByUrl(removed).orElseThrow();
        long snapshot = writer.saveSuccess(removedCategory.getId(), TriggerType.SCHEDULED, CLOCK.instant(),
                CLOCK.instant(), List.of()).getId();

        synchronise(config(new ScraperProperties.HostEntry(host, "mediamarkt", false, List.of(kept))));

        assertThat(categories.findByUrl(removed)).hasValueSatisfying(c -> assertThat(c.isActive()).isFalse());
        assertThat(categories.findByUrl(kept)).hasValueSatisfying(c -> assertThat(c.isActive()).isTrue());
        assertThat(jdbc.queryForObject("select count(*) from scrape where id = ?", Integer.class, snapshot)).isEqualTo(1);

        synchronise(config(new ScraperProperties.HostEntry(host, "mediamarkt", false, List.of(kept, removed))));

        assertThat(categories.findByUrl(removed)).hasValueSatisfying(c -> {
            assertThat(c.isActive()).isTrue();
            assertThat(c.getId()).isEqualTo(removedCategory.getId());
        });
    }

    @Test
    void hostMovedToAnotherAdapterKeepsItsCategories() {
        String host = TestData.uniqueHost("sync");
        String url = "https://" + host + "/agd-do-zabudowy/plyty-do-zabudowy";
        synchronise(config(new ScraperProperties.HostEntry(host, "mediamarkt", false, List.of(url))));
        long categoryId = categories.findByUrl(url).orElseThrow().getId();

        synchronise(config(new ScraperProperties.HostEntry(host, "mediaexpert", false, List.of(url))));

        assertThat(hosts.findByName(host)).hasValueSatisfying(entity -> assertThat(entity.getRetailer()).isEqualTo("mediaexpert"));
        assertThat(categories.findByUrl(url)).hasValueSatisfying(c -> assertThat(c.getId()).isEqualTo(categoryId));
    }

    @Test
    void runningTwiceWithTheSameConfigurationChangesNothing() {
        String host = TestData.uniqueHost("sync");
        ScraperProperties properties = config(new ScraperProperties.HostEntry(host, "mediamarkt", false,
                List.of("https://" + host + "/pl/category/a.html")));
        synchronise(properties);
        int before = jdbc.queryForObject("select count(*) from category", Integer.class);

        synchronise(properties);

        assertThat(jdbc.queryForObject("select count(*) from category", Integer.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from host where name = ?", Integer.class, host)).isEqualTo(1);
    }

    @Test
    @DisplayName("the application context synchronised its configured host at startup, and it is still active")
    void startupSynchronisedTheConfiguredHost() {
        assertThat(hosts.findByName("shop.invalid")).isPresent();
        assertThat(categories.findByUrl("https://shop.invalid/pl/category/configured.html"))
                .hasValueSatisfying(category -> assertThat(category.isActive()).isTrue());
    }
}
