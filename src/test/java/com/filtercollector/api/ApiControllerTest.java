package com.filtercollector.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.filtercollector.collection.ScrapeInProgressException;
import com.filtercollector.collection.ScrapeService;
import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.FilterType;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.support.Entities;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(controllers = {HostController.class, CategoryController.class})
class ApiControllerTest {

    private static final Instant SCRAPED_AT = Instant.parse("2026-12-02T03:00:05.512Z");
    private static final Instant STARTED_AT = Instant.parse("2026-12-02T03:00:41.120Z");
    private static final Instant FINISHED_AT = Instant.parse("2026-12-02T03:00:41.402Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ApiQueries queries;

    @MockitoBean
    private ScrapeService scrapeService;

    private static CategoryFiltersDto coffeeSnapshot() {
        return new CategoryFiltersDto(1L, "mediamarkt.pl", "https://mediamarkt.pl/pl/category/ekspresy-cisnieniowe-25687.html",
                30L, SCRAPED_AT, List.of(
                new FilterDto(1, "Promocje i oferty MediaMarkt", FilterType.LIST, null, null, null, List.of(
                        new AttributeDto(1, "Cyber Week", 82), new AttributeDto(2, "MediaMarkt poleca", 14))),
                new FilterDto(2, "Cena", FilterType.RANGE, "zł", new BigDecimal("284"), new BigDecimal("10899"), List.of()),
                new FilterDto(3, "Marka", FilterType.LIST, null, null, null, List.of(
                        new AttributeDto(1, "PHILIPS", 40), new AttributeDto(2, "Wysyłka w 24h", null),
                        new AttributeDto(3, "Electrolux", 0)))));
    }

    private static JsonNode body(ResultActions result) throws Exception {
        return JSON.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static ResultActions assertProblem(ResultActions result, int status, String code, String path)
            throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.title").isString())
                .andExpect(jsonPath("$.detail").isString())
                .andExpect(jsonPath("$.instance").value(path));
    }

    @Nested
    @DisplayName("GET /api/v1/hosts")
    class Hosts {

        @Test
        void listsHostsWithRetailerActivityAndCategoryCountInTheOrderGiven() throws Exception {
            when(queries.hosts()).thenReturn(List.of(
                    new HostDto("mediamarkt.pl", "mediamarkt", true, 4),
                    new HostDto("www.mediaexpert.pl", "mediaexpert", true, 4)));

            mvc.perform(get("/api/v1/hosts"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$", hasSize(2)))
                    .andExpect(jsonPath("$[0].host").value("mediamarkt.pl"))
                    .andExpect(jsonPath("$[0].retailer").value("mediamarkt"))
                    .andExpect(jsonPath("$[0].active").value(true))
                    .andExpect(jsonPath("$[0].categoryCount").value(4))
                    .andExpect(jsonPath("$[1].host").value("www.mediaexpert.pl"));
        }

        @Test
        void emptyListIsAnEmptyArray() throws Exception {
            when(queries.hosts()).thenReturn(List.of());

            mvc.perform(get("/api/v1/hosts")).andExpect(status().isOk()).andExpect(content().json("[]"));
        }
    }

    @Nested
    @DisplayName("GET /api/v1/hosts/{host}/categories")
    class Categories {

        @Test
        void hostNameWithDotsIsPassedWhole() throws Exception {
            when(queries.categoriesOfHost("www.mediaexpert.pl")).thenReturn(List.of());

            mvc.perform(get("/api/v1/hosts/www.mediaexpert.pl/categories")).andExpect(status().isOk());

            verify(queries).categoriesOfHost("www.mediaexpert.pl");
        }

        @Test
        void categoryShowsUrlLatestSnapshotAndLastAttemptWithExplicitNulls() throws Exception {
            when(queries.categoriesOfHost("www.mediaexpert.pl")).thenReturn(List.of(
                    new CategoryDto(5L, "www.mediaexpert.pl", "https://www.mediaexpert.pl/smartfony-i-zegarki/smartfony", true,
                            null, new ScrapeDto(31L, TriggerType.SCHEDULED, ScrapeOutcome.BLOCKED, STARTED_AT, FINISHED_AT,
                            403, "Anti-bot challenge detected (cf-mitigated: challenge); bypass is out of scope", null)),
                    new CategoryDto(6L, "www.mediaexpert.pl", "https://www.mediaexpert.pl/agd-do-zabudowy/plyty-do-zabudowy",
                            true, new SnapshotSummaryDto(40L, SCRAPED_AT, TriggerType.MANUAL, 20), null)));

            ResultActions result = mvc.perform(get("/api/v1/hosts/www.mediaexpert.pl/categories"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value(5))
                    .andExpect(jsonPath("$[0].host").value("www.mediaexpert.pl"))
                    .andExpect(jsonPath("$[0].url").value("https://www.mediaexpert.pl/smartfony-i-zegarki/smartfony"))
                    .andExpect(jsonPath("$[0].active").value(true))
                    .andExpect(jsonPath("$[0].lastScrape.id").value(31))
                    .andExpect(jsonPath("$[0].lastScrape.trigger").value("SCHEDULED"))
                    .andExpect(jsonPath("$[0].lastScrape.outcome").value("BLOCKED"))
                    .andExpect(jsonPath("$[0].lastScrape.startedAt").value("2026-12-02T03:00:41.120Z"))
                    .andExpect(jsonPath("$[0].lastScrape.finishedAt").value("2026-12-02T03:00:41.402Z"))
                    .andExpect(jsonPath("$[0].lastScrape.httpStatus").value(403))
                    .andExpect(jsonPath("$[1].latestSnapshot.snapshotId").value(40))
                    .andExpect(jsonPath("$[1].latestSnapshot.scrapedAt").value("2026-12-02T03:00:05.512Z"))
                    .andExpect(jsonPath("$[1].latestSnapshot.trigger").value("MANUAL"))
                    .andExpect(jsonPath("$[1].latestSnapshot.filterCount").value(20));

            JsonNode categories = body(result);
            assertThat(categories.get(0).has("latestSnapshot")).isTrue();
            assertThat(categories.get(0).get("latestSnapshot").isNull()).isTrue();
            assertThat(categories.get(0).get("lastScrape").get("filterCount").isNull()).isTrue();
            assertThat(categories.get(1).get("lastScrape").isNull()).isTrue();
        }

        @Test
        @DisplayName("unknown host is 404 HOST_NOT_FOUND")
        void unknownHostIsNotFound() throws Exception {
            when(queries.categoriesOfHost("euro.com.pl")).thenThrow(NotFoundException.host("euro.com.pl"));

            assertProblem(mvc.perform(get("/api/v1/hosts/euro.com.pl/categories")), 404, "HOST_NOT_FOUND",
                    "/api/v1/hosts/euro.com.pl/categories");
        }
    }

    @Nested
    @DisplayName("GET /api/v1/categories/{id}/filters")
    class LatestFilters {

        @Test
        void snapshotMetadataAndOrderedFiltersWithExplicitPositions() throws Exception {
            when(queries.latestFilters(1L)).thenReturn(coffeeSnapshot());

            mvc.perform(get("/api/v1/categories/1/filters"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.categoryId").value(1))
                    .andExpect(jsonPath("$.host").value("mediamarkt.pl"))
                    .andExpect(jsonPath("$.url").value("https://mediamarkt.pl/pl/category/ekspresy-cisnieniowe-25687.html"))
                    .andExpect(jsonPath("$.snapshotId").value(30))
                    .andExpect(jsonPath("$.scrapedAt").value("2026-12-02T03:00:05.512Z"))
                    .andExpect(jsonPath("$.filters[*].position").value(contains(1, 2, 3)))
                    .andExpect(jsonPath("$.filters[*].name").value(contains(
                            "Promocje i oferty MediaMarkt", "Cena", "Marka")))
                    .andExpect(jsonPath("$.filters[0].type").value("LIST"))
                    .andExpect(jsonPath("$.filters[0].attributes[0].position").value(1))
                    .andExpect(jsonPath("$.filters[0].attributes[0].value").value("Cyber Week"))
                    .andExpect(jsonPath("$.filters[0].attributes[0].productCount").value(82))
                    .andExpect(jsonPath("$.filters[1].type").value("RANGE"))
                    .andExpect(jsonPath("$.filters[1].unit").value("zł"))
                    .andExpect(jsonPath("$.filters[1].minValue").value(284))
                    .andExpect(jsonPath("$.filters[1].maxValue").value(10899))
                    .andExpect(jsonPath("$.filters[1].attributes", hasSize(0)));
        }

        @Test
        @DisplayName("a missing count is JSON null and an explicit zero is 0; nullable fields are always present")
        void nullAndZeroCountsAreDistinctAndNullsAreExplicit() throws Exception {
            when(queries.latestFilters(1L)).thenReturn(coffeeSnapshot());

            JsonNode snapshot = body(mvc.perform(get("/api/v1/categories/1/filters")).andExpect(status().isOk()));

            JsonNode brand = snapshot.get("filters").get(2);
            assertThat(brand.get("attributes").get(1).has("productCount")).isTrue();
            assertThat(brand.get("attributes").get(1).get("productCount").isNull()).isTrue();
            assertThat(brand.get("attributes").get(2).get("productCount").isIntegralNumber()).isTrue();
            assertThat(brand.get("attributes").get(2).get("productCount").intValue()).isZero();
            JsonNode promotions = snapshot.get("filters").get(0);
            for (String field : List.of("unit", "minValue", "maxValue")) {
                assertThat(promotions.has(field)).as(field).isTrue();
                assertThat(promotions.get(field).isNull()).as(field).isTrue();
            }
        }

        @Test
        void decimalBoundsAreSerialisedAsExactNumbers() throws Exception {
            when(queries.latestFilters(2L)).thenReturn(new CategoryFiltersDto(2L, "mediamarkt.pl",
                    "https://mediamarkt.pl/pl/category/smartfony-25983.html", 31L, SCRAPED_AT, List.of(
                    new FilterDto(1, "Cena", FilterType.RANGE, "zł", new BigDecimal("255.16000366210938"),
                            new BigDecimal("15999"), List.of()))));

            String json = mvc.perform(get("/api/v1/categories/2/filters")).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();

            assertThat(json).contains("\"minValue\":255.16000366210938").contains("\"maxValue\":15999");
        }

        @Test
        @DisplayName("a snapshot with no filters returns filters: []")
        void emptySnapshotHasAnEmptyFilterArray() throws Exception {
            when(queries.latestFilters(3L)).thenReturn(new CategoryFiltersDto(3L, "mediamarkt.pl",
                    "https://mediamarkt.pl/pl/category/x.html", 32L, SCRAPED_AT, List.of()));

            mvc.perform(get("/api/v1/categories/3/filters"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.filters").isArray())
                    .andExpect(jsonPath("$.filters", hasSize(0)));
        }

        @Test
        void unknownCategoryIsNotFound() throws Exception {
            when(queries.latestFilters(99L)).thenThrow(NotFoundException.category(99L));

            assertProblem(mvc.perform(get("/api/v1/categories/99/filters")), 404, "CATEGORY_NOT_FOUND",
                    "/api/v1/categories/99/filters");
        }

        @Test
        @DisplayName("a category without a successful snapshot is 404 NO_SUCCESSFUL_SNAPSHOT")
        void categoryWithoutSnapshotIsNotFound() throws Exception {
            when(queries.latestFilters(7L)).thenThrow(NotFoundException.noSuccessfulSnapshot(7L));

            assertProblem(mvc.perform(get("/api/v1/categories/7/filters")), 404, "NO_SUCCESSFUL_SNAPSHOT",
                    "/api/v1/categories/7/filters");
        }

        @Test
        void nonNumericCategoryIdIsABadRequest() throws Exception {
            assertProblem(mvc.perform(get("/api/v1/categories/abc/filters")), 400, "BAD_REQUEST",
                    "/api/v1/categories/abc/filters");
            verifyNoInteractions(queries);
        }
    }

    @Nested
    @DisplayName("Snapshot history")
    class History {

        @Test
        void snapshotsUseDefaultPaging() throws Exception {
            when(queries.snapshots(1L, 0, 20)).thenReturn(new SnapshotPageDto(List.of(
                    new SnapshotSummaryDto(31L, SCRAPED_AT.plusSeconds(60), TriggerType.MANUAL, 20),
                    new SnapshotSummaryDto(30L, SCRAPED_AT, TriggerType.SCHEDULED, 20)), 0, 20, 2, 1));

            mvc.perform(get("/api/v1/categories/1/snapshots"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].snapshotId").value(contains(31, 30)))
                    .andExpect(jsonPath("$.items[0].scrapedAt").value("2026-12-02T03:01:05.512Z"))
                    .andExpect(jsonPath("$.items[0].trigger").value("MANUAL"))
                    .andExpect(jsonPath("$.items[0].filterCount").value(20))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.totalItems").value(2))
                    .andExpect(jsonPath("$.totalPages").value(1));
        }

        @Test
        void explicitPagingIsPassedThrough() throws Exception {
            when(queries.snapshots(1L, 3, 100)).thenReturn(new SnapshotPageDto(List.of(), 3, 100, 2, 1));

            mvc.perform(get("/api/v1/categories/1/snapshots").param("page", "3").param("size", "100"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items", hasSize(0)));
        }

        @Test
        @DisplayName("the largest allowed page (1000000) is passed through at the largest size")
        void largestAllowedPageIsPassedThrough() throws Exception {
            when(queries.snapshots(1L, 1_000_000, 100)).thenReturn(new SnapshotPageDto(List.of(), 1_000_000, 100, 2, 1));

            mvc.perform(get("/api/v1/categories/1/snapshots").param("page", "1000000").param("size", "100"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(1_000_000))
                    .andExpect(jsonPath("$.items", hasSize(0)));
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"size=0", "size=101", "page=-1", "page=1000001", "page=2147483647", "size=abc", "page=1.5"})
        void invalidPagingIsABadRequest(String query) throws Exception {
            assertProblem(mvc.perform(get("/api/v1/categories/1/snapshots?" + query)), 400, "BAD_REQUEST",
                    "/api/v1/categories/1/snapshots");
            verify(queries, never()).snapshots(anyLong(), anyInt(), anyInt());
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource(delimiter = '|', value = {
                "size=101         | size: must be less than or equal to 100",
                "size=0           | size: must be greater than or equal to 1",
                "page=-1          | page: must be greater than or equal to 0",
                "page=1000001     | page: must be less than or equal to 1000000",
                "page=-1&size=0   | page: must be greater than or equal to 0; size: must be greater than or equal to 1"})
        @DisplayName("an out-of-range paging parameter is named with its constraint in the detail")
        void outOfRangePagingNamesTheParameterAndItsConstraint(String query, String detail) throws Exception {
            assertProblem(mvc.perform(get("/api/v1/categories/1/snapshots?" + query)), 400, "BAD_REQUEST",
                    "/api/v1/categories/1/snapshots")
                    .andExpect(jsonPath("$.detail").value(detail));
        }

        @Test
        void snapshotsOfUnknownCategoryAreNotFound() throws Exception {
            when(queries.snapshots(99L, 0, 20)).thenThrow(NotFoundException.category(99L));

            assertProblem(mvc.perform(get("/api/v1/categories/99/snapshots")), 404, "CATEGORY_NOT_FOUND",
                    "/api/v1/categories/99/snapshots");
        }

        @Test
        void historicalSnapshotFiltersHaveTheSameShapeAsTheLatest() throws Exception {
            when(queries.snapshotFilters(1L, 30L)).thenReturn(coffeeSnapshot());

            mvc.perform(get("/api/v1/categories/1/snapshots/30/filters"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.snapshotId").value(30))
                    .andExpect(jsonPath("$.filters[2].attributes[0].value").value("PHILIPS"));
        }

        @Test
        void unknownSnapshotIsNotFound() throws Exception {
            when(queries.snapshotFilters(1L, 999L)).thenThrow(NotFoundException.snapshot(1L, 999L));

            assertProblem(mvc.perform(get("/api/v1/categories/1/snapshots/999/filters")), 404, "SNAPSHOT_NOT_FOUND",
                    "/api/v1/categories/1/snapshots/999/filters");
        }
    }

    @Nested
    @DisplayName("POST /api/v1/categories/{id}/scrapes")
    class ManualTrigger {

        private ScrapeEntity recorded(ScrapeEntity entity, long id) {
            ReflectionTestUtils.setField(entity, "id", id);
            return entity;
        }

        @Test
        @DisplayName("a successful attempt is 201 with the recorded attempt and Location of the new snapshot's filters")
        void successfulScrapeIs201WithTheRecordedAttemptAndItsSnapshotLocation() throws Exception {
            when(scrapeService.scrape(1L, TriggerType.MANUAL))
                    .thenReturn(recorded(Entities.success(TriggerType.MANUAL, STARTED_AT, FINISHED_AT, 20), 32L));

            ResultActions result = mvc.perform(post("/api/v1/categories/1/scrapes"))
                    .andExpect(status().isCreated())
                    .andExpect(header().string("Location", "/api/v1/categories/1/snapshots/32/filters"))
                    .andExpect(jsonPath("$.id").value(32))
                    .andExpect(jsonPath("$.trigger").value("MANUAL"))
                    .andExpect(jsonPath("$.outcome").value("SUCCESS"))
                    .andExpect(jsonPath("$.startedAt").value("2026-12-02T03:00:41.120Z"))
                    .andExpect(jsonPath("$.finishedAt").value("2026-12-02T03:00:41.402Z"))
                    .andExpect(jsonPath("$.filterCount").value(20));

            JsonNode scrape = body(result);
            assertThat(scrape.get("httpStatus").isNull()).isTrue();
            assertThat(scrape.get("message").isNull()).isTrue();
            verify(queries).requireScrapableCategory(1L);
        }

        @Test
        @DisplayName("a failed attempt is still 201 but has no Location, because it is not a readable snapshot")
        void failedScrapeIsStill201WithItsOutcomeAndNoLocation() throws Exception {
            when(scrapeService.scrape(2L, TriggerType.MANUAL)).thenReturn(recorded(Entities.failure(TriggerType.MANUAL,
                    STARTED_AT, FINISHED_AT, ScrapeOutcome.BLOCKED, 403, "Anti-bot challenge detected"), 33L));

            mvc.perform(post("/api/v1/categories/2/scrapes"))
                    .andExpect(status().isCreated())
                    .andExpect(header().doesNotExist("Location"))
                    .andExpect(jsonPath("$.outcome").value("BLOCKED"))
                    .andExpect(jsonPath("$.httpStatus").value(403))
                    .andExpect(jsonPath("$.message").value("Anti-bot challenge detected"));
        }

        @Test
        @DisplayName("the trigger accepts no URL; a url parameter or body is ignored")
        void urlParameterAndBodyAreIgnored() throws Exception {
            when(scrapeService.scrape(1L, TriggerType.MANUAL))
                    .thenReturn(recorded(Entities.success(TriggerType.MANUAL, STARTED_AT, FINISHED_AT, 0), 34L));

            mvc.perform(post("/api/v1/categories/1/scrapes").param("url", "https://attacker.example/")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"http://169.254.169.254/\"}"))
                    .andExpect(status().isCreated());

            verify(scrapeService).scrape(1L, TriggerType.MANUAL);
            verifyNoMoreInteractions(scrapeService);
        }

        @Test
        void unknownCategoryIs404AndNothingIsScraped() throws Exception {
            doThrow(NotFoundException.category(99L)).when(queries).requireScrapableCategory(99L);

            assertProblem(mvc.perform(post("/api/v1/categories/99/scrapes")), 404, "CATEGORY_NOT_FOUND",
                    "/api/v1/categories/99/scrapes");
            verifyNoInteractions(scrapeService);
        }

        @Test
        void inactiveCategoryIs409() throws Exception {
            doThrow(ConflictException.inactiveCategory(8L)).when(queries).requireScrapableCategory(8L);

            assertProblem(mvc.perform(post("/api/v1/categories/8/scrapes")), 409, "CATEGORY_INACTIVE",
                    "/api/v1/categories/8/scrapes");
            verifyNoInteractions(scrapeService);
        }

        @Test
        @DisplayName("a scrape already running is 409 SCRAPE_IN_PROGRESS")
        void runningScrapeIs409() throws Exception {
            when(scrapeService.scrape(1L, TriggerType.MANUAL)).thenThrow(new ScrapeInProgressException(1L));

            assertProblem(mvc.perform(post("/api/v1/categories/1/scrapes")), 409, "SCRAPE_IN_PROGRESS",
                    "/api/v1/categories/1/scrapes");
        }

        @Test
        void getIsNotAllowedOnTheTrigger() throws Exception {
            assertProblem(mvc.perform(get("/api/v1/categories/1/scrapes")), 405, "METHOD_NOT_ALLOWED",
                    "/api/v1/categories/1/scrapes");
            verifyNoInteractions(scrapeService);
        }
    }

    @Nested
    @DisplayName("One error shape for framework and application errors")
    class Errors {

        @Test
        void unknownPathIs404WithTheProblemShape() throws Exception {
            assertProblem(mvc.perform(get("/api/v1/nothing-here")), 404, "NOT_FOUND", "/api/v1/nothing-here");
        }

        @Test
        void wrongMethodIs405() throws Exception {
            assertProblem(mvc.perform(delete("/api/v1/hosts")), 405, "METHOD_NOT_ALLOWED", "/api/v1/hosts");
        }

        @Test
        void unexpectedErrorIs500WithoutInternalDetails() throws Exception {
            when(queries.hosts()).thenThrow(new IllegalStateException("connection to db-internal:5432 refused"));

            assertProblem(mvc.perform(get("/api/v1/hosts")), 500, "INTERNAL_ERROR", "/api/v1/hosts")
                    .andExpect(jsonPath("$.detail").value(not(containsString("db-internal"))));
        }

        @Test
        void errorBodiesShareTheSameFields() throws Exception {
            when(queries.latestFilters(7L)).thenThrow(NotFoundException.noSuccessfulSnapshot(7L));

            JsonNode applicationError = body(mvc.perform(get("/api/v1/categories/7/filters")));
            JsonNode validationError = body(mvc.perform(get("/api/v1/categories/1/snapshots?size=0")));
            JsonNode routingError = body(mvc.perform(get("/api/v1/nothing-here")));

            for (JsonNode error : List.of(applicationError, validationError, routingError)) {
                assertThat(error.propertyNames()).contains("title", "status", "detail", "instance", "code");
            }
            assertThat(applicationError.propertyNames()).containsExactlyInAnyOrderElementsOf(routingError.propertyNames());
        }
    }
}
