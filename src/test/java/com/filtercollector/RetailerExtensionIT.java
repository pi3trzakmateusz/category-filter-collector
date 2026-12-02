package com.filtercollector;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import com.filtercollector.collection.ScrapeScheduler;
import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.RetailerAdapter;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.scraping.ScrapedCategory;
import com.filtercollector.support.Loopback;
import com.filtercollector.support.PostgresTestConfiguration;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.SimpleTriggerContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=" + Loopback.ADDRESS,
        "scraper.schedule.cron=0 15 4 29 2 *",
        "scraper.schedule.zone=Europe/Warsaw",
        "scraper.hosts[0].host=probe.example",
        "scraper.hosts[0].retailer=probe",
        "scraper.hosts[0].categories[0]=https://probe.example/category/one",
        "scraper.hosts[0].categories[1]=https://probe.example/category/two",
        "scraper.hosts[0].categories[2]=https://probe.example/category/never-succeeds"
})
@Import({PostgresTestConfiguration.class, RetailerExtensionIT.ProbeConfiguration.class})
class RetailerExtensionIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean
        ProbeAdapter probeAdapter(HikariDataSource dataSource) {
            return new ProbeAdapter(dataSource);
        }
    }

    record Observation(URI url, boolean transactionActive, boolean synchronizationActive, int activeConnections) {
    }

    static final class ProbeAdapter implements RetailerAdapter {
        private final HikariDataSource dataSource;
        final List<Observation> observations = new CopyOnWriteArrayList<>();
        volatile Function<URI, List<ExtractedFilter>> behaviour = ProbeAdapter::defaultFilters;

        ProbeAdapter(HikariDataSource dataSource) {
            this.dataSource = dataSource;
        }

        static List<ExtractedFilter> defaultFilters(URI url) {
            if (url.getPath().equals("/category/never-succeeds")) {
                throw new ScrapeException(ScrapeOutcome.NETWORK_ERROR, "probe site unreachable");
            }
            return List.of(ExtractedFilter.list("Kolor", null, List.of(new ExtractedAttribute("Czarny", 12),
                            new ExtractedAttribute("Biały", null))),
                    ExtractedFilter.list("Marka", null, List.of(new ExtractedAttribute("Probe", 0))));
        }

        @Override
        public String retailerId() {
            return "probe";
        }

        @Override
        public ScrapedCategory scrape(URI url) {
            observations.add(new Observation(url, TransactionSynchronizationManager.isActualTransactionActive(),
                    TransactionSynchronizationManager.isSynchronizationActive(),
                    dataSource.getHikariPoolMXBean().getActiveConnections()));
            return new ScrapedCategory(url, behaviour.apply(url));
        }
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @LocalServerPort
    private int port;
    @Autowired
    private ProbeAdapter probe;
    @Autowired
    private ScrapeScheduler scheduler;
    @Autowired
    private ScheduledTaskHolder scheduledTasks;

    @AfterEach
    void resetProbe() {
        probe.behaviour = ProbeAdapter::defaultFilters;
        probe.observations.clear();
    }

    private record ApiResponse(int status, JsonNode json) {
    }

    private HttpRequest request(String method, String path) {
        return HttpRequest.newBuilder(Loopback.uri(port, path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
    }

    private static ApiResponse toApiResponse(HttpResponse<String> response) {
        return new ApiResponse(response.statusCode(), response.body().isEmpty() ? null : JSON.readTree(response.body()));
    }

    private ApiResponse api(String method, String path) {
        try {
            return toApiResponse(http.send(request(method, path), HttpResponse.BodyHandlers.ofString()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private long categoryId(String path) {
        for (JsonNode category : api("GET", "/api/v1/hosts/probe.example/categories").json()) {
            if (category.get("url").stringValue().equals("https://probe.example" + path)) {
                return category.get("id").longValue();
            }
        }
        throw new AssertionError("No probe category " + path);
    }

    @Test
    @DisplayName("a host configured for the new retailer is listed and scraped by its adapter")
    void newRetailerNeedsOnlyAnAdapterAndConfiguration() {
        JsonNode hosts = api("GET", "/api/v1/hosts").json();
        assertThat(hosts.size()).isEqualTo(1);
        assertThat(hosts.get(0).get("host").stringValue()).isEqualTo("probe.example");
        assertThat(hosts.get(0).get("retailer").stringValue()).isEqualTo("probe");
        assertThat(hosts.get(0).get("categoryCount").intValue()).isEqualTo(3);
        long categoryId = categoryId("/category/one");

        ApiResponse scrape = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");

        assertThat(scrape.status()).isEqualTo(201);
        assertThat(scrape.json().get("outcome").stringValue()).isEqualTo("SUCCESS");
        JsonNode filters = api("GET", "/api/v1/categories/" + categoryId + "/filters").json().get("filters");
        assertThat(filters.get(0).get("name").stringValue()).isEqualTo("Kolor");
        assertThat(filters.get(0).get("attributes").get(1).get("productCount").isNull()).isTrue();
        assertThat(filters.get(1).get("attributes").get(0).get("productCount").intValue()).isZero();
        assertThat(probe.observations).extracting(Observation::url)
                .containsExactly(URI.create("https://probe.example/category/one"));
    }

    @Test
    @DisplayName("no transaction and no database connection is held while the adapter runs")
    void adapterRunsOutsideAnyTransaction() {
        api("POST", "/api/v1/categories/" + categoryId("/category/one") + "/scrapes");
        scheduler.runDaily();

        assertThat(probe.observations).extracting(observation -> observation.url().getPath())
                .contains("/category/one", "/category/never-succeeds");
        assertThat(probe.observations).allSatisfy(observation -> {
            assertThat(observation.transactionActive()).as("transaction active").isFalse();
            assertThat(observation.synchronizationActive()).as("transaction synchronization active").isFalse();
            assertThat(observation.activeConnections()).as("connections checked out").isZero();
        });
    }

    @Test
    @DisplayName("a second trigger while the first runs is 409 SCRAPE_IN_PROGRESS; the first completes")
    void concurrentTriggerIsRejected() throws Exception {
        long categoryId = categoryId("/category/two");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        probe.behaviour = url -> {
            if (!url.getPath().equals("/category/two")) {
                return ProbeAdapter.defaultFilters(url);
            }
            entered.countDown();
            try {
                if (!release.await(20, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("never released");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return ProbeAdapter.defaultFilters(url);
        };
        try {
            CompletableFuture<HttpResponse<String>> first = http.sendAsync(
                    request("POST", "/api/v1/categories/" + categoryId + "/scrapes"), HttpResponse.BodyHandlers.ofString());
            assertThat(entered.await(20, TimeUnit.SECONDS)).as("first trigger reached the adapter").isTrue();

            ApiResponse second = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");
            scheduler.runDaily();

            assertThat(second.status()).isEqualTo(409);
            assertThat(second.json().get("code").stringValue()).isEqualTo("SCRAPE_IN_PROGRESS");
            assertThat(probe.observations).extracting(Observation::url)
                    .filteredOn(url -> url.getPath().equals("/category/two")).hasSize(1);
            release.countDown();
            ApiResponse completed = toApiResponse(first.get(20, TimeUnit.SECONDS));
            assertThat(completed.status()).isEqualTo(201);
            assertThat(completed.json().get("outcome").stringValue()).isEqualTo("SUCCESS");
        } finally {
            release.countDown();
        }
        assertThat(api("POST", "/api/v1/categories/" + categoryId + "/scrapes").status()).isEqualTo(201);
    }

    @Test
    @DisplayName("the daily trigger uses the configured cron expression in the configured zone")
    void dailyTriggerFollowsTheConfiguredCronAndZone() {
        CronTask task = scheduledTasks.getScheduledTasks().stream()
                .map(ScheduledTask::getTask)
                .filter(CronTask.class::isInstance)
                .map(CronTask.class::cast)
                .filter(cron -> cron.toString().contains("ScrapeScheduler.runDaily"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No cron task for ScrapeScheduler.runDaily"));

        Instant next = task.getTrigger().nextExecution(
                new SimpleTriggerContext(Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC)));

        assertThat(task.getExpression()).isEqualTo("0 15 4 29 2 *");
        assertThat(next).isEqualTo(Instant.parse("2028-02-29T03:15:00Z"));
    }
}
