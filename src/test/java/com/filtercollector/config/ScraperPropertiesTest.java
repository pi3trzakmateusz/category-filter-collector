package com.filtercollector.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.ZoneId;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

class ScraperPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ScraperProperties.class)
    static class PropertiesOnly {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(PropertiesOnly.class);

    @Test
    @DisplayName("shipped defaults are a daily Warsaw run, bounded timeouts and a polite delay")
    void shippedDefaults() {
        runner.run(context -> {
            ScraperProperties properties = context.getBean(ScraperProperties.class);

            assertThat(properties.schedule().cron()).isEqualTo("0 0 4 * * *");
            assertThat(properties.schedule().zone()).isEqualTo(ZoneId.of("Europe/Warsaw"));
            ScraperProperties.Http http = properties.http();
            assertThat(http.userAgent()).isEqualTo("category-filter-collector/1.0").doesNotContain("Mozilla", "Chrome");
            assertThat(http.timeout()).isLessThanOrEqualTo(Duration.ofSeconds(30));
            assertThat(http.maxBodySize()).isEqualTo(DataSize.ofMegabytes(10));
            assertThat(http.maxAttempts()).isEqualTo(3);
            assertThat(http.maxRedirects()).isEqualTo(2);
            assertThat(http.minDelayPerHost()).isGreaterThanOrEqualTo(Duration.ofSeconds(2));
        });
    }

    @Test
    @DisplayName("the shipped configuration lists the two example retailers with https category URLs")
    void shippedHostsAndCategories() {
        runner.run(context -> {
            ScraperProperties properties = context.getBean(ScraperProperties.class);

            assertThat(properties.hosts()).extracting(ScraperProperties.HostEntry::host, ScraperProperties.HostEntry::retailer)
                    .containsExactly(
                            tuple("mediamarkt.pl", "mediamarkt"),
                            tuple("www.mediaexpert.pl", "mediaexpert"));
            assertThat(properties.hosts()).allSatisfy(host -> {
                assertThat(host.allowInsecure()).isFalse();
                assertThat(host.categories()).hasSize(4).allSatisfy(url ->
                        assertThat(CategoryUrls.normalise(url, host.host(), false)).isEqualTo(url));
            });
        });
    }

    @Test
    @DisplayName("the demo profile replaces the hosts with local fixture hosts only")
    void demoProfileUsesOnlyFixtureHosts() {
        runner.withPropertyValues("spring.profiles.active=demo").run(context -> {
            ScraperProperties properties = context.getBean(ScraperProperties.class);

            assertThat(properties.hosts()).extracting(ScraperProperties.HostEntry::host)
                    .containsExactly("mediamarkt-fixture", "mediaexpert-fixture");
            assertThat(properties.hosts()).allSatisfy(host -> assertThat(host.allowInsecure()).isTrue());
            assertThat(properties.hosts().get(1).categories()).containsExactly(
                    "http://mediaexpert-fixture:8080/agd-do-zabudowy/plyty-grzewcze",
                    "http://mediaexpert-fixture:8080/agd-do-zabudowy/plyty-do-zabudowy");
        });
    }

    @Test
    @DisplayName("cron and zone are configurable by property")
    void scheduleIsConfigurable() {
        runner.withPropertyValues("scraper.schedule.cron=0 30 2 * * MON-FRI", "scraper.schedule.zone=UTC")
                .run(context -> {
                    ScraperProperties properties = context.getBean(ScraperProperties.class);

                    assertThat(properties.schedule().cron()).isEqualTo("0 30 2 * * MON-FRI");
                    assertThat(properties.schedule().zone()).isEqualTo(ZoneId.of("UTC"));
                });
    }

    @Test
    void hostNamesAreStoredLowerCase() {
        runner.withPropertyValues("scraper.hosts[0].host= MediaMarkt.PL ", "scraper.hosts[0].retailer=mediamarkt",
                        "scraper.hosts[0].categories[0]=https://mediamarkt.pl/pl/category/x.html")
                .run(context -> assertThat(context.getBean(ScraperProperties.class).hosts().getFirst().host())
                        .isEqualTo("mediamarkt.pl"));
    }

    @Test
    void zeroAttemptsFailsStartup() {
        runner.withPropertyValues("scraper.http.max-attempts=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void negativeRedirectLimitFailsStartup() {
        runner.withPropertyValues("scraper.http.max-redirects=-1")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void hostWithoutCategoriesFailsStartup() {
        runner.withPropertyValues("scraper.hosts[0].host=mediamarkt.pl", "scraper.hosts[0].retailer=mediamarkt")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void hostWithoutRetailerFailsStartup() {
        runner.withPropertyValues("scraper.hosts[0].host=mediamarkt.pl",
                        "scraper.hosts[0].categories[0]=https://mediamarkt.pl/pl/category/x.html")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void invalidZoneFailsStartup() {
        runner.withPropertyValues("scraper.schedule.zone=Mars/Olympus")
                .run(context -> assertThat(context).hasFailed());
    }
}
