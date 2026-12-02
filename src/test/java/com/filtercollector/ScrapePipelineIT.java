package com.filtercollector;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.filtercollector.collection.ScrapeScheduler;
import com.filtercollector.support.Fixtures;
import com.filtercollector.support.Loopback;
import com.filtercollector.support.PostgresTestConfiguration;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=" + Loopback.ADDRESS)
@Import(PostgresTestConfiguration.class)
class ScrapePipelineIT {

    private static final Path DEMO_SITE = Path.of("demo", "wiremock").toAbsolutePath();
    private static final WireMockServer FIXTURE_SITE = startFixtureSite();
    private static final String MISSING_PATH = "/pl/category/nieistniejaca-kategoria-99999999.html";
    private static final String COFFEE_PATH = "/pl/category/ekspresy-cisnieniowe-25687.html";
    private static final String EXAMPLE_PATH = "/agd-do-zabudowy/plyty-grzewcze";
    private static final String HOBS_PATH = "/agd-do-zabudowy/plyty-do-zabudowy";
    private static final ZoneId SCHEDULE_ZONE = ZoneId.of("Europe/Warsaw");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @LocalServerPort
    private int port;
    @Autowired
    private ScrapeScheduler scheduler;
    @Autowired
    private JdbcTemplate jdbc;

    private static WireMockServer startFixtureSite() {
        WireMockServer server = new WireMockServer(Loopback.wireMock()
                .usingFilesUnderDirectory(DEMO_SITE.toString()));
        server.start();
        return server;
    }

    private static String mediaMarktBase() {
        return "http://localhost:" + FIXTURE_SITE.port();
    }

    private static String mediaExpertBase() {
        return "http://127.0.0.1:" + FIXTURE_SITE.port();
    }

    @DynamicPropertySource
    static void fixtureHosts(DynamicPropertyRegistry registry) {
        registry.add("scraper.schedule.cron", () -> "-");
        registry.add("scraper.http.min-delay-per-host", () -> "0s");
        registry.add("scraper.http.initial-backoff", () -> "10ms");
        registry.add("scraper.hosts[0].host", () -> "localhost");
        registry.add("scraper.hosts[0].retailer", () -> "mediamarkt");
        registry.add("scraper.hosts[0].allow-insecure", () -> "true");
        registry.add("scraper.hosts[0].categories[0]", () -> mediaMarktBase() + COFFEE_PATH);
        registry.add("scraper.hosts[0].categories[1]", () -> mediaMarktBase() + MISSING_PATH);
        registry.add("scraper.hosts[1].host", () -> "127.0.0.1");
        registry.add("scraper.hosts[1].retailer", () -> "mediaexpert");
        registry.add("scraper.hosts[1].allow-insecure", () -> "true");
        registry.add("scraper.hosts[1].categories[0]", () -> mediaExpertBase() + EXAMPLE_PATH);
        registry.add("scraper.hosts[1].categories[1]", () -> mediaExpertBase() + HOBS_PATH);
    }

    @BeforeAll
    static void localhostReachesTheFixtureSite() throws UnknownHostException {
        Loopback.requireLocalhostResolvesToAddress();
    }

    @AfterAll
    static void stopFixtureSite() {
        FIXTURE_SITE.stop();
    }

    @BeforeEach
    void resetFixtureSite() {
        assertThat(sendToFixtureAdmin("/__admin/mappings/reset", "").statusCode()).isEqualTo(200);
        FIXTURE_SITE.resetRequests();
        FIXTURE_SITE.stubFor(get(MISSING_PATH).willReturn(aResponse().withStatus(404)
                .withHeader("Content-Type", "text/html; charset=utf-8")
                .withBody(Fixtures.read("mediamarkt/not-found-404.preloaded-state-excerpt.html"))));
    }

    private record ApiResponse(int status, String contentType, String location, JsonNode json) {
    }

    private ApiResponse api(String method, String path) {
        HttpRequest request = HttpRequest.newBuilder(Loopback.uri(port, path))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .header("Accept", "application/json")
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode json = response.body().isEmpty() ? null : JSON.readTree(response.body());
            return new ApiResponse(response.statusCode(), response.headers().firstValue("Content-Type").orElse(""),
                    response.headers().firstValue("Location").orElse(null), json);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private HttpResponse<String> sendToFixtureAdmin(String path, String body) {
        HttpRequest request = HttpRequest.newBuilder(Loopback.uri(FIXTURE_SITE.port(), path))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", "application/json")
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void postOverride(String file) throws IOException {
        String mapping = Files.readString(DEMO_SITE.resolve("overrides").resolve(file));
        assertThat(sendToFixtureAdmin("/__admin/mappings", mapping).statusCode()).isEqualTo(201);
    }

    private long categoryId(String host, String url) {
        ApiResponse listing = api("GET", "/api/v1/hosts/" + host + "/categories");
        assertThat(listing.status()).isEqualTo(200);
        for (JsonNode category : listing.json()) {
            if (category.get("url").stringValue().equals(url)) {
                return category.get("id").longValue();
            }
        }
        throw new AssertionError("No category " + url + " in " + listing.json());
    }

    private JsonNode categoryListing(String host, long categoryId) {
        for (JsonNode category : api("GET", "/api/v1/hosts/" + host + "/categories").json()) {
            if (category.get("id").longValue() == categoryId) {
                return category;
            }
        }
        throw new AssertionError("Category " + categoryId + " not listed");
    }

    private static List<String> describe(JsonNode filters) {
        List<String> described = new ArrayList<>();
        for (JsonNode filter : filters) {
            List<String> values = new ArrayList<>();
            for (JsonNode attribute : filter.get("attributes")) {
                JsonNode count = attribute.get("productCount");
                values.add(attribute.get("position").intValue() + " " + attribute.get("value").stringValue() + "="
                        + (count.isNull() ? "null" : count.intValue()));
            }
            described.add(filter.get("position").intValue() + " " + filter.get("name").stringValue() + ": "
                    + String.join(", ", values));
        }
        return described;
    }

    private static void assertContiguousPositions(JsonNode filters) {
        for (int i = 0; i < filters.size(); i++) {
            JsonNode filter = filters.get(i);
            assertThat(filter.get("position").intValue()).isEqualTo(i + 1);
            JsonNode attributes = filter.get("attributes");
            for (int j = 0; j < attributes.size(); j++) {
                assertThat(attributes.get(j).get("position").intValue()).isEqualTo(j + 1);
            }
        }
    }

    private static List<String> requestedPaths() {
        return FIXTURE_SITE.getAllServeEvents().stream().map(event -> event.getRequest().getUrl()).toList();
    }

    private int countScrapes(long categoryId, String outcome) {
        return jdbc.queryForObject("select count(*) from scrape where category_id = ? and outcome = ?", Integer.class,
                categoryId, outcome);
    }

    @Test
    @DisplayName("GET /hosts lists both configured fixture hosts with retailer and category count")
    void hostsAreListed() {
        ApiResponse hosts = api("GET", "/api/v1/hosts");

        assertThat(hosts.status()).isEqualTo(200);
        assertThat(hosts.json().size()).isEqualTo(2);
        assertThat(hosts.json().get(0).get("host").stringValue()).isEqualTo("127.0.0.1");
        assertThat(hosts.json().get(0).get("retailer").stringValue()).isEqualTo("mediaexpert");
        assertThat(hosts.json().get(0).get("active").booleanValue()).isTrue();
        assertThat(hosts.json().get(0).get("categoryCount").intValue()).isEqualTo(2);
        assertThat(hosts.json().get(1).get("host").stringValue()).isEqualTo("localhost");
        assertThat(hosts.json().get(1).get("retailer").stringValue()).isEqualTo("mediamarkt");
        assertThat(hosts.json().get(1).get("categoryCount").intValue()).isEqualTo(2);
    }

    @Test
    @DisplayName("categories of a host are listed by id with their configured URLs; host match ignores case")
    void categoriesAreListed() {
        ApiResponse categories = api("GET", "/api/v1/hosts/LOCALHOST/categories");

        assertThat(categories.status()).isEqualTo(200);
        List<String> urls = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        categories.json().forEach(category -> {
            urls.add(category.get("url").stringValue());
            ids.add(category.get("id").longValue());
            assertThat(category.get("host").stringValue()).isEqualTo("localhost");
            assertThat(category.get("active").booleanValue()).isTrue();
            assertThat(category.has("latestSnapshot")).isTrue();
            assertThat(category.has("lastScrape")).isTrue();
        });
        assertThat(urls).containsExactly(mediaMarktBase() + COFFEE_PATH, mediaMarktBase() + MISSING_PATH);
        assertThat(ids).isSorted();
    }

    @Test
    @DisplayName("the real MediaMarkt coffee page through fetch, parse, persist and API")
    void mediaMarktCoffeeMachinesEndToEnd() {
        long categoryId = categoryId("localhost", mediaMarktBase() + COFFEE_PATH);

        ApiResponse scrape = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");

        assertThat(scrape.status()).isEqualTo(201);
        assertThat(scrape.json().get("outcome").stringValue()).isEqualTo("SUCCESS");
        assertThat(scrape.json().get("trigger").stringValue()).isEqualTo("MANUAL");
        assertThat(scrape.json().get("filterCount").intValue()).isEqualTo(20);
        ApiResponse latest = api("GET", "/api/v1/categories/" + categoryId + "/filters");
        assertThat(latest.status()).isEqualTo(200);
        assertThat(latest.json().get("snapshotId").longValue()).isEqualTo(scrape.json().get("id").longValue());
        assertThat(latest.json().get("scrapedAt").stringValue()).isEqualTo(scrape.json().get("finishedAt").stringValue());
        assertThat(scrape.location()).isEqualTo("/api/v1/categories/" + categoryId + "/snapshots/"
                + scrape.json().get("id").longValue() + "/filters");
        ApiResponse created = api("GET", scrape.location());
        assertThat(created.status()).isEqualTo(200);
        assertThat(created.json()).isEqualTo(latest.json());
        JsonNode filters = latest.json().get("filters");
        assertThat(filters.size()).isEqualTo(20);
        assertContiguousPositions(filters);
        List<String> names = new ArrayList<>();
        filters.forEach(filter -> names.add(filter.get("name").stringValue()));
        assertThat(names).containsExactly("Promocje i oferty MediaMarkt", "Cena", "Marka", "Dostępność", "Ocena klienta",
                "Rodzaj kawy", "Cechy szczególne", "Zasilanie", "Kolor dominujący", "Kolor", "Sprzedawca",
                "Moc maksymalna", "Współpraca ze SmartHome", "Szerokość wnęki", "Liczba kubków", "Głębokość",
                "Pojemność zbiornika na wodę", "Rozwiązania AI", "Funkcje AI", "Stan produktu");
        JsonNode price = filters.get(1);
        assertThat(price.get("type").stringValue()).isEqualTo("RANGE");
        assertThat(price.get("unit").stringValue()).isEqualTo("zł");
        assertThat(price.get("minValue").decimalValue()).isEqualByComparingTo("284");
        assertThat(price.get("maxValue").decimalValue()).isEqualByComparingTo("10899");
        assertThat(price.get("attributes").size()).isZero();
        JsonNode brand = filters.get(2);
        assertThat(brand.get("attributes").size()).isEqualTo(33);
        assertThat(describe(filters).get(2)).startsWith("3 Marka: 1 PHILIPS=40, 2 DE LONGHI=14, 3 JURA=17, 4 SIEMENS=27");
        assertThat(describe(filters).get(7))
                .isEqualTo("8 Zasilanie: 1 Sieciowe=204, 2 Sieciowe/akumulator=14, 3 Bateria=3, 4 Sieciowe/baterie/akumulator=3");
        assertThat(requestedPaths()).containsExactly(COFFEE_PATH);
    }

    @Test
    @DisplayName("the real captured Media Expert state through the two-request flow")
    void mediaExpertRealStateEndToEnd() {
        long categoryId = categoryId("127.0.0.1", mediaExpertBase() + HOBS_PATH);

        ApiResponse scrape = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");

        assertThat(scrape.status()).isEqualTo(201);
        assertThat(scrape.json().get("outcome").stringValue()).isEqualTo("SUCCESS");
        assertThat(scrape.json().get("filterCount").intValue()).isEqualTo(20);
        JsonNode filters = api("GET", "/api/v1/categories/" + categoryId + "/filters").json().get("filters");
        assertContiguousPositions(filters);
        List<String> described = describe(filters);
        assertThat(described.getFirst()).isEqualTo("1 DOSTĘPNOŚĆ: 1 Dostępny natychmiast=455");
        assertThat(described.get(4)).startsWith("5 MARKA: 1 ELECTROLUX=80, 2 BOSCH=49, 3 SAMSUNG=28, 4 HISENSE=13, 5 AMICA=60, ");
        assertThat(filters.get(4).get("attributes").size()).isEqualTo(44);
        assertThat(described.get(12)).startsWith("13 WYKONANIE PŁYTY GRZEWCZEJ: 1 Stal nierdzewna=79, ");
        assertThat(described.getLast()).isEqualTo("20 OCENA UŻYTKOWNIKÓW: 1 5=120, 2 od 4=479, 3 od 3=505, 4 od 2=514, 5 od 1=517");
        assertThat(requestedPaths()).containsExactlyInAnyOrder(HOBS_PATH, "/spark-state/demo-plyty-do-zabudowy");
    }

    @Test
    @DisplayName("a MediaMarkt 404 page is NOT_FOUND and creates no snapshot")
    void notFoundCreatesNoSnapshot() {
        long categoryId = categoryId("localhost", mediaMarktBase() + MISSING_PATH);

        ApiResponse scrape = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");

        assertThat(scrape.status()).isEqualTo(201);
        assertThat(scrape.json().get("outcome").stringValue()).isEqualTo("NOT_FOUND");
        assertThat(scrape.json().get("httpStatus").intValue()).isEqualTo(404);
        assertThat(scrape.json().get("filterCount").isNull()).isTrue();
        assertThat(scrape.location()).isNull();
        ApiResponse latest = api("GET", "/api/v1/categories/" + categoryId + "/filters");
        assertThat(latest.status()).isEqualTo(404);
        assertThat(latest.json().get("code").stringValue()).isEqualTo("NO_SUCCESSFUL_SNAPSHOT");
        assertThat(api("GET", "/api/v1/categories/" + categoryId + "/snapshots").json().get("totalItems").intValue()).isZero();
        assertThat(countScrapes(categoryId, "SUCCESS")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from scrape_filter f join scrape s on s.id = f.scrape_id "
                + "where s.category_id = ?", Integer.class, categoryId)).isZero();
        assertThat(requestedPaths()).containsExactly(MISSING_PATH);
    }

    @Test
    @DisplayName("assignment example v1 -> v2 -> broken -> blocked keeps history")
    void assignmentExampleHistoryIsPreservedAcrossChangesAndFailures() throws IOException {
        long categoryId = categoryId("127.0.0.1", mediaExpertBase() + EXAMPLE_PATH);
        int snapshotsBefore = api("GET", "/api/v1/categories/" + categoryId + "/snapshots").json().get("totalItems").intValue();

        ApiResponse first = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");
        assertThat(first.status()).isEqualTo(201);
        assertThat(first.json().get("outcome").stringValue()).isEqualTo("SUCCESS");
        assertThat(first.json().get("filterCount").intValue()).isEqualTo(2);
        long v1 = first.json().get("id").longValue();
        List<String> version1 = List.of(
                "1 Status: 1 Nowość=22, 2 Dostępny=269, 3 Niedostępny=10, 4 Wysyłka w 24h=262",
                "2 Producent: 1 Amica=43, 2 Amzchef=1, 3 Beko=33, 4 Bosch=35, 5 Candy=2, 6 Ciarko Design=5");
        assertThat(describe(api("GET", "/api/v1/categories/" + categoryId + "/filters").json().get("filters")))
                .containsExactlyElementsOf(version1);

        postOverride("me-plyty-grzewcze-v2.json");
        ApiResponse second = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");
        assertThat(second.json().get("outcome").stringValue()).isEqualTo("SUCCESS");
        long v2 = second.json().get("id").longValue();
        assertThat(v2).isNotEqualTo(v1);
        JsonNode latestV2 = api("GET", "/api/v1/categories/" + categoryId + "/filters").json();
        assertThat(latestV2.get("snapshotId").longValue()).isEqualTo(v2);
        assertThat(describe(latestV2.get("filters"))).containsExactly(
                "1 Status: 1 Nowość=22, 2 Dostępny=271, 3 Niedostępny=10, 4 Wysyłka w 24h=null",
                "2 Producent: 1 Amica=43, 2 Amzchef=1, 3 Beko=33, 4 Bosch=36, 5 Candy=2, 6 Ciarko Design=5, 7 Electrolux=0");
        JsonNode express = latestV2.get("filters").get(0).get("attributes").get(3);
        assertThat(express.has("productCount")).isTrue();
        assertThat(express.get("productCount").isNull()).isTrue();
        assertThat(latestV2.get("filters").get(1).get("attributes").get(6).get("productCount").isIntegralNumber()).isTrue();

        postOverride("me-plyty-grzewcze-broken.json");
        ApiResponse broken = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");
        assertThat(broken.status()).isEqualTo(201);
        assertThat(broken.json().get("outcome").stringValue()).isEqualTo("UNRECOGNISED_STRUCTURE");
        assertThat(broken.json().get("filterCount").isNull()).isTrue();
        assertThat(api("GET", "/api/v1/categories/" + categoryId + "/filters").json().get("snapshotId").longValue())
                .isEqualTo(v2);
        JsonNode listing = categoryListing("127.0.0.1", categoryId);
        assertThat(listing.get("lastScrape").get("outcome").stringValue()).isEqualTo("UNRECOGNISED_STRUCTURE");
        assertThat(listing.get("lastScrape").get("id").longValue()).isEqualTo(broken.json().get("id").longValue());
        assertThat(listing.get("latestSnapshot").get("snapshotId").longValue()).isEqualTo(v2);

        FIXTURE_SITE.resetRequests();
        postOverride("me-plyty-grzewcze-blocked.json");
        ApiResponse blocked = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");
        assertThat(blocked.json().get("outcome").stringValue()).isEqualTo("BLOCKED");
        assertThat(blocked.json().get("httpStatus").intValue()).isEqualTo(403);
        assertThat(requestedPaths()).containsExactly(EXAMPLE_PATH);
        assertThat(api("GET", "/api/v1/categories/" + categoryId + "/filters").json().get("snapshotId").longValue())
                .isEqualTo(v2);

        JsonNode history = api("GET", "/api/v1/categories/" + categoryId + "/snapshots").json();
        assertThat(history.get("totalItems").intValue()).isEqualTo(snapshotsBefore + 2);
        assertThat(history.get("items").get(0).get("snapshotId").longValue()).isEqualTo(v2);
        assertThat(history.get("items").get(1).get("snapshotId").longValue()).isEqualTo(v1);
        JsonNode earlier = api("GET", "/api/v1/categories/" + categoryId + "/snapshots/" + v1 + "/filters").json();
        assertThat(describe(earlier.get("filters"))).containsExactlyElementsOf(version1);
        ApiResponse failedAsSnapshot = api("GET", "/api/v1/categories/" + categoryId + "/snapshots/"
                + broken.json().get("id").longValue() + "/filters");
        assertThat(failedAsSnapshot.status()).isEqualTo(404);
        assertThat(failedAsSnapshot.json().get("code").stringValue()).isEqualTo("SNAPSHOT_NOT_FOUND");

        assertThat(sendToFixtureAdmin("/__admin/mappings/reset", "").statusCode()).isEqualTo(200);
        ApiResponse again = api("POST", "/api/v1/categories/" + categoryId + "/scrapes");
        assertThat(again.json().get("outcome").stringValue()).isEqualTo("SUCCESS");
        JsonNode latestAgain = api("GET", "/api/v1/categories/" + categoryId + "/filters").json();
        assertThat(latestAgain.get("snapshotId").longValue()).isNotIn(v1, v2);
        assertThat(describe(latestAgain.get("filters"))).containsExactlyElementsOf(version1);
    }

    @Test
    @DisplayName("a daily run scrapes each category once, isolates failures, requests only listing data")
    void scheduledRunsScrapeEachCategoryOncePerDay() {
        Map<String, Long> ids = Map.of(
                "coffee", categoryId("localhost", mediaMarktBase() + COFFEE_PATH),
                "missing", categoryId("localhost", mediaMarktBase() + MISSING_PATH),
                "example", categoryId("127.0.0.1", mediaExpertBase() + EXAMPLE_PATH),
                "hobs", categoryId("127.0.0.1", mediaExpertBase() + HOBS_PATH));
        Instant startOfToday = LocalDate.now(SCHEDULE_ZONE).atStartOfDay(SCHEDULE_ZONE).toInstant();
        Map<String, Boolean> hadSnapshotToday = new HashMap<>();
        Map<String, Integer> snapshotsBefore = new HashMap<>();
        ids.forEach((name, id) -> {
            hadSnapshotToday.put(name, jdbc.queryForObject("select count(*) from scrape where category_id = ? "
                    + "and outcome = 'SUCCESS' and finished_at >= ?", Integer.class, id,
                    Timestamp.from(startOfToday)) > 0);
            snapshotsBefore.put(name, countScrapes(id, "SUCCESS"));
        });
        int notFoundBefore = countScrapes(ids.get("missing"), "NOT_FOUND");

        scheduler.runDaily();
        scheduler.runDaily();

        for (String name : List.of("coffee", "example", "hobs")) {
            int expected = snapshotsBefore.get(name) + (hadSnapshotToday.get(name) ? 0 : 1);
            assertThat(countScrapes(ids.get(name), "SUCCESS")).as(name).isEqualTo(expected);
        }
        assertThat(countScrapes(ids.get("missing"), "SUCCESS")).isZero();
        assertThat(countScrapes(ids.get("missing"), "NOT_FOUND")).isEqualTo(notFoundBefore + 2);
        assertThat(jdbc.queryForList("select trigger_type from scrape where category_id = ? order by id desc limit 2",
                String.class, ids.get("missing"))).containsOnly("SCHEDULED");
        Set<String> allowed = Set.of(COFFEE_PATH, MISSING_PATH, EXAMPLE_PATH, HOBS_PATH,
                "/spark-state/demo-plyty-grzewcze-v1", "/spark-state/demo-plyty-do-zabudowy");
        assertThat(requestedPaths()).isNotEmpty().allSatisfy(path -> assertThat(allowed).contains(path));
        assertThat(FIXTURE_SITE.getAllServeEvents()).extracting(ServeEvent::getRequest)
                .allSatisfy(request -> assertThat(request.getHeader("User-Agent")).isEqualTo("category-filter-collector/1.0"));
    }

    @Test
    @DisplayName("health reports UP including the database")
    void healthIncludesTheDatabase() {
        ApiResponse health = api("GET", "/actuator/health");

        assertThat(health.status()).isEqualTo(200);
        assertThat(health.json().get("status").stringValue()).isEqualTo("UP");
        assertThat(health.json().get("components").get("db").get("status").stringValue()).isEqualTo("UP");
    }

    @Test
    @DisplayName("errors through the real stack share the problem shape and code")
    void errorsThroughTheRealStack() {
        ApiResponse unknownHost = api("GET", "/api/v1/hosts/euro.com.pl/categories");
        ApiResponse unknownCategory = api("GET", "/api/v1/categories/999999/filters");
        ApiResponse unknownTrigger = api("POST", "/api/v1/categories/999999/scrapes");
        ApiResponse badPaging = api("GET", "/api/v1/categories/1/snapshots?size=500");

        assertThat(List.of(unknownHost, unknownCategory, unknownTrigger, badPaging))
                .extracting(response -> response.json().get("code").stringValue())
                .containsExactly("HOST_NOT_FOUND", "CATEGORY_NOT_FOUND", "CATEGORY_NOT_FOUND", "BAD_REQUEST");
        assertThat(List.of(unknownHost, unknownCategory, unknownTrigger, badPaging))
                .extracting(ApiResponse::status).containsExactly(404, 404, 404, 400);
        assertThat(List.of(unknownHost, unknownCategory, unknownTrigger, badPaging)).allSatisfy(response -> {
            assertThat(response.contentType()).startsWith("application/problem+json");
            assertThat(response.json().has("instance")).isTrue();
            assertThat(response.json().has("detail")).isTrue();
        });
        assertThat(requestedPaths()).isEmpty();
    }

    @Test
    @DisplayName("page 1000000 at size 100 is served from the database; any larger page is 400, never a 500")
    void pageNumberIsBoundedAndTheLargestPageIsServed() {
        long categoryId = categoryId("localhost", mediaMarktBase() + COFFEE_PATH);
        String snapshots = "/api/v1/categories/" + categoryId + "/snapshots";

        ApiResponse largest = api("GET", snapshots + "?page=1000000&size=100");
        ApiResponse beyond = api("GET", snapshots + "?page=1000001&size=100");
        ApiResponse intMax = api("GET", snapshots + "?page=2147483647&size=100");

        assertThat(largest.status()).as("body %s", largest.json()).isEqualTo(200);
        assertThat(largest.json().get("page").intValue()).isEqualTo(1_000_000);
        assertThat(largest.json().get("items").size()).isZero();
        assertThat(List.of(beyond, intMax)).allSatisfy(response -> {
            assertThat(response.status()).as("body %s", response.json()).isEqualTo(400);
            assertThat(response.json().get("code").stringValue()).isEqualTo("BAD_REQUEST");
            assertThat(response.json().get("detail").stringValue()).startsWith("page: ");
        });
    }
}
