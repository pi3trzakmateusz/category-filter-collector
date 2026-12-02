package com.filtercollector.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;

import com.filtercollector.config.ScraperProperties;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.HostRepository;
import com.filtercollector.scraping.RetailerAdapter;
import com.filtercollector.scraping.RetailerAdapters;
import com.filtercollector.scraping.ScrapedCategory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.util.unit.DataSize;

@DisplayName("Configuration is validated before the application serves requests")
class CategorySynchronizerTest {

    private static final RetailerAdapters ADAPTERS = new RetailerAdapters(List.of(adapter("mediamarkt"), adapter("mediaexpert")));

    private static RetailerAdapter adapter(String id) {
        return new RetailerAdapter() {
            @Override
            public String retailerId() {
                return id;
            }

            @Override
            public ScrapedCategory scrape(URI categoryUrl) {
                throw new AssertionError("Validation must not scrape");
            }
        };
    }

    private static ScraperProperties properties(ScraperProperties.HostEntry... hosts) {
        return new ScraperProperties(
                new ScraperProperties.Schedule("-", ZoneId.of("Europe/Warsaw")),
                new ScraperProperties.Http("ua", Duration.ofSeconds(20), DataSize.ofMegabytes(10), 3, Duration.ofSeconds(2),
                        Duration.ofSeconds(30), 5, Duration.ofSeconds(2)),
                List.of(hosts));
    }

    private static ScraperProperties.HostEntry host(String name, String retailer, boolean insecure, String... urls) {
        return new ScraperProperties.HostEntry(name, retailer, insecure, List.of(urls));
    }

    private static void create(ScraperProperties properties) {
        new CategorySynchronizer(properties, ADAPTERS, mock(HostRepository.class), mock(CategoryRepository.class),
                Clock.systemUTC());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ScraperProperties.class)
    @Import(CategorySynchronizer.class)
    static class SynchronizerOnly {
        @Bean
        RetailerAdapters retailerAdapters() {
            return ADAPTERS;
        }

        @Bean
        HostRepository hostRepository() {
            return mock(HostRepository.class);
        }

        @Bean
        CategoryRepository categoryRepository() {
            return mock(CategoryRepository.class);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    private final ApplicationContextRunner application = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(SynchronizerOnly.class);

    @Test
    void shippedConfigurationStartsTheApplication() {
        application.run(context -> assertThat(context).hasNotFailed().hasSingleBean(CategorySynchronizer.class));
    }

    @Test
    void configuredUrlWithAQueryStringStopsTheApplication() {
        application.withPropertyValues("scraper.hosts[0].host=mediamarkt.pl", "scraper.hosts[0].retailer=mediamarkt",
                        "scraper.hosts[0].categories[0]=https://mediamarkt.pl/pl/category/smartfony-25983.html?page=2")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("query");
                });
    }

    @Test
    void configuredUrlOnAHostOutsideTheAllowListStopsTheApplication() {
        application.withPropertyValues("scraper.hosts[0].host=mediamarkt.pl", "scraper.hosts[0].retailer=mediamarkt",
                        "scraper.hosts[0].categories[0]=https://169.254.169.254/latest/meta-data")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void validConfigurationIsAccepted() {
        assertThatCode(() -> create(properties(
                host("mediamarkt.pl", "mediamarkt", false, "https://mediamarkt.pl/pl/category/smartfony-25983.html"),
                host("www.mediaexpert.pl", "mediaexpert", false, "https://www.mediaexpert.pl/smartfony-i-zegarki/smartfony"),
                host("mediaexpert-fixture", "mediaexpert", true, "http://mediaexpert-fixture:8080/agd-do-zabudowy/plyty-grzewcze"))))
                .doesNotThrowAnyException();
    }

    @Test
    void categoryUrlWithAQueryStringFailsStartup() {
        assertThatThrownBy(() -> create(properties(host("mediamarkt.pl", "mediamarkt", false,
                "https://mediamarkt.pl/pl/category/smartfony-25983.html?sort=currentprice+asc"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mediamarkt.pl");
    }

    @Test
    void categoryUrlOnAHostOutsideItsEntryFailsStartup() {
        assertThatThrownBy(() -> create(properties(host("mediamarkt.pl", "mediamarkt", false,
                "https://attacker.example/pl/category/smartfony-25983.html"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void plainHttpForANormalHostFailsStartup() {
        assertThatThrownBy(() -> create(properties(host("mediamarkt.pl", "mediamarkt", false,
                "http://mediamarkt.pl/pl/category/smartfony-25983.html"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unknownRetailerFailsStartup() {
        assertThatThrownBy(() -> create(properties(host("euro.com.pl", "euro", false, "https://euro.com.pl/telefony.bhtml"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("euro");
    }

    @Test
    void duplicateHostFailsStartup() {
        assertThatThrownBy(() -> create(properties(
                host("mediamarkt.pl", "mediamarkt", false, "https://mediamarkt.pl/pl/category/a.html"),
                host("MediaMarkt.pl", "mediamarkt", false, "https://mediamarkt.pl/pl/category/b.html"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sameCategoryWrittenTwoWaysFailsStartup() {
        assertThatThrownBy(() -> create(properties(host("mediamarkt.pl", "mediamarkt", false,
                "https://mediamarkt.pl/pl/category/smartfony-25983.html",
                "HTTPS://MEDIAMARKT.PL:443/pl/category/smartfony-25983.html"))))
                .isInstanceOf(IllegalStateException.class);
    }
}
