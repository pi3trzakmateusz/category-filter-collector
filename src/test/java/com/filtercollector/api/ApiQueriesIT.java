package com.filtercollector.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import com.filtercollector.collection.SnapshotWriter;
import com.filtercollector.persistence.CategoryEntity;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.HostEntity;
import com.filtercollector.persistence.HostRepository;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.support.PersistenceIntegrationTest;
import com.filtercollector.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@PersistenceIntegrationTest
class ApiQueriesIT {

    private static final Instant DAY = Instant.parse("2026-12-02T03:00:00Z");

    @Autowired
    private ApiQueries queries;
    @Autowired
    private SnapshotWriter writer;
    @Autowired
    private HostRepository hosts;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private TransactionTemplate transactions;

    private TestData data;
    private HostEntity host;
    private CategoryEntity hobs;
    private CategoryEntity coffee;

    @BeforeEach
    void createHostWithCategories() {
        data = new TestData(hosts, categories);
        host = data.host(TestData.uniqueHost("queries"), "mediaexpert");
        hobs = data.category(host, "/agd-do-zabudowy/plyty-grzewcze");
        coffee = data.category(host, "/agd-male/ekspresy-i-kawa/ekspresy-cisnieniowe");
    }

    private static List<ExtractedFilter> version(int availableCount, Integer expressCount) {
        return List.of(
                ExtractedFilter.list("Status", null, List.of(new ExtractedAttribute("Nowość", 22),
                        new ExtractedAttribute("Dostępny", availableCount), new ExtractedAttribute("Niedostępny", 10),
                        new ExtractedAttribute("Wysyłka w 24h", expressCount))),
                ExtractedFilter.list("Producent", null, List.of(new ExtractedAttribute("Amica", 43),
                        new ExtractedAttribute("Amzchef", 1), new ExtractedAttribute("Beko", 33))));
    }

    private long success(CategoryEntity category, Instant finishedAt, List<ExtractedFilter> filters) {
        return writer.saveSuccess(category.getId(), TriggerType.SCHEDULED, finishedAt.minusSeconds(2), finishedAt, filters)
                .getId();
    }

    private long failure(CategoryEntity category, Instant finishedAt, ScrapeOutcome outcome, Integer status) {
        return writer.saveFailure(category.getId(), TriggerType.SCHEDULED, finishedAt.minusSeconds(1), finishedAt,
                outcome, status, outcome.name()).getId();
    }

    @Nested
    @DisplayName("Latest snapshot")
    class Latest {

        @Test
        @DisplayName("a later failure does not replace the latest successful snapshot")
        void laterFailureDoesNotHideTheLatestSnapshot() {
            long v1 = success(hobs, DAY, version(269, 262));
            failure(hobs, DAY.plusSeconds(3_600), ScrapeOutcome.UNRECOGNISED_STRUCTURE, null);

            CategoryFiltersDto latest = queries.latestFilters(hobs.getId());

            assertThat(latest.snapshotId()).isEqualTo(v1);
            assertThat(latest.scrapedAt()).isEqualTo(DAY);
            assertThat(latest.categoryId()).isEqualTo(hobs.getId());
            assertThat(latest.host()).isEqualTo(host.getName());
            assertThat(latest.url()).isEqualTo(hobs.getUrl());
        }

        @Test
        @DisplayName("two successes on one day keep both; the later one is the default, the earlier unchanged")
        void secondSuccessOnTheSameDayBecomesLatestAndTheFirstStaysReadable() {
            long v1 = success(hobs, DAY, version(269, 262));
            long v2 = success(hobs, DAY.plusSeconds(600), version(271, null));

            CategoryFiltersDto latest = queries.latestFilters(hobs.getId());
            CategoryFiltersDto earlier = queries.snapshotFilters(hobs.getId(), v1);

            assertThat(latest.snapshotId()).isEqualTo(v2);
            assertThat(latest.filters().get(0).attributes().get(1).productCount()).isEqualTo(271);
            assertThat(latest.filters().get(0).attributes().get(3).productCount()).isNull();
            assertThat(earlier.snapshotId()).isEqualTo(v1);
            assertThat(earlier.filters().get(0).attributes().get(1).productCount()).isEqualTo(269);
            assertThat(earlier.filters().get(0).attributes().get(3).productCount()).isEqualTo(262);
        }

        @Test
        void latestIsChosenByCompletionTimeNotByInsertionOrder() {
            long later = success(hobs, DAY.plusSeconds(600), version(271, 1));
            success(hobs, DAY, version(269, 2));

            assertThat(queries.latestFilters(hobs.getId()).snapshotId()).isEqualTo(later);
        }

        @Test
        void equalCompletionTimesAreResolvedByTheNewerSnapshot() {
            success(hobs, DAY, version(269, 2));
            long newer = success(hobs, DAY, version(271, 1));

            assertThat(queries.latestFilters(hobs.getId()).snapshotId()).isEqualTo(newer);
        }

        @Test
        void filtersAndAttributesComeWithExplicitContiguousPositions() {
            success(hobs, DAY, version(269, 262));

            CategoryFiltersDto latest = queries.latestFilters(hobs.getId());

            assertThat(latest.filters()).extracting(FilterDto::position).containsExactly(1, 2);
            assertThat(latest.filters()).extracting(FilterDto::name).containsExactly("Status", "Producent");
            assertThat(latest.filters().get(0).attributes()).extracting(AttributeDto::position).containsExactly(1, 2, 3, 4);
            assertThat(latest.filters().get(0).attributes()).extracting(AttributeDto::value)
                    .containsExactly("Nowość", "Dostępny", "Niedostępny", "Wysyłka w 24h");
            assertThat(latest.filters().get(1).attributes()).extracting(AttributeDto::value)
                    .containsExactly("Amica", "Amzchef", "Beko");
        }

        @Test
        void rangeFilterWithoutAttributesIsReturnedInPlace() {
            success(coffee, DAY, List.of(ExtractedFilter.list("Promocje", null, List.of(new ExtractedAttribute("Cyber Week", 82))),
                    ExtractedFilter.range("Cena", "zł", new BigDecimal("284"), new BigDecimal("10899")),
                    ExtractedFilter.list("Marka", null, List.of(new ExtractedAttribute("PHILIPS", 40)))));

            CategoryFiltersDto latest = queries.latestFilters(coffee.getId());

            assertThat(latest.filters()).extracting(FilterDto::name).containsExactly("Promocje", "Cena", "Marka");
            assertThat(latest.filters().get(1).attributes()).isEmpty();
            assertThat(latest.filters().get(1).unit()).isEqualTo("zł");
        }

        @Test
        @DisplayName("an empty snapshot is served with an empty filter list")
        void emptySnapshotIsServed() {
            long empty = success(coffee, DAY, List.of());

            CategoryFiltersDto latest = queries.latestFilters(coffee.getId());

            assertThat(latest.snapshotId()).isEqualTo(empty);
            assertThat(latest.filters()).isEmpty();
        }

        @Test
        @DisplayName("only failures so far means NO_SUCCESSFUL_SNAPSHOT")
        void onlyFailuresMeansNoSnapshot() {
            failure(hobs, DAY, ScrapeOutcome.BLOCKED, 403);

            assertThatThrownBy(() -> queries.latestFilters(hobs.getId()))
                    .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.code()).isEqualTo("NO_SUCCESSFUL_SNAPSHOT"));
        }

        @Test
        void unknownCategoryIsCategoryNotFound() {
            assertThatThrownBy(() -> queries.latestFilters(-5L))
                    .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.code()).isEqualTo("CATEGORY_NOT_FOUND"));
        }
    }

    @Nested
    @DisplayName("History")
    class History {

        @Test
        void snapshotListIsNewestFirstAndExcludesFailures() {
            long v1 = success(hobs, DAY, version(269, 262));
            failure(hobs, DAY.plusSeconds(60), ScrapeOutcome.NETWORK_ERROR, null);
            long v2 = success(hobs, DAY.plusSeconds(120), version(271, null));
            long v3 = success(hobs, DAY.plusSeconds(86_400), version(272, 1));

            SnapshotPageDto page = queries.snapshots(hobs.getId(), 0, 20);

            assertThat(page.items()).extracting(SnapshotSummaryDto::snapshotId).containsExactly(v3, v2, v1);
            assertThat(page.items()).extracting(SnapshotSummaryDto::filterCount).containsOnly(2);
            assertThat(page.items().getFirst().scrapedAt()).isEqualTo(DAY.plusSeconds(86_400));
            assertThat(page.totalItems()).isEqualTo(3);
            assertThat(page.totalPages()).isEqualTo(1);
        }

        @Test
        void snapshotListIsPaged() {
            long v1 = success(hobs, DAY, version(1, 1));
            long v2 = success(hobs, DAY.plusSeconds(60), version(2, 2));
            success(hobs, DAY.plusSeconds(120), version(3, 3));

            SnapshotPageDto second = queries.snapshots(hobs.getId(), 1, 2);

            assertThat(second.items()).extracting(SnapshotSummaryDto::snapshotId).containsExactly(v1);
            assertThat(second.page()).isEqualTo(1);
            assertThat(second.size()).isEqualTo(2);
            assertThat(second.totalItems()).isEqualTo(3);
            assertThat(second.totalPages()).isEqualTo(2);
            assertThat(queries.snapshots(hobs.getId(), 0, 2).items()).extracting(SnapshotSummaryDto::snapshotId)
                    .doesNotContain(v1).contains(v2);
        }

        @Test
        void categoryWithoutSnapshotsHasAnEmptyHistory() {
            SnapshotPageDto page = queries.snapshots(coffee.getId(), 0, 20);

            assertThat(page.items()).isEmpty();
            assertThat(page.totalItems()).isZero();
        }

        @Test
        void historyOfAnUnknownCategoryIsNotFound() {
            assertThatThrownBy(() -> queries.snapshots(-5L, 0, 20))
                    .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.code()).isEqualTo("CATEGORY_NOT_FOUND"));
        }

        @Test
        void failedAttemptIsNotASnapshot() {
            long failed = failure(hobs, DAY, ScrapeOutcome.BLOCKED, 403);

            assertThatThrownBy(() -> queries.snapshotFilters(hobs.getId(), failed))
                    .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.code()).isEqualTo("SNAPSHOT_NOT_FOUND"));
        }

        @Test
        void snapshotOfAnotherCategoryIsNotFound() {
            long coffeeSnapshot = success(coffee, DAY, version(1, 1));

            assertThatThrownBy(() -> queries.snapshotFilters(hobs.getId(), coffeeSnapshot))
                    .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.code()).isEqualTo("SNAPSHOT_NOT_FOUND"));
        }

        @Test
        void unknownSnapshotIsNotFound() {
            assertThatThrownBy(() -> queries.snapshotFilters(hobs.getId(), Long.MAX_VALUE))
                    .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.code()).isEqualTo("SNAPSHOT_NOT_FOUND"));
        }
    }

    @Nested
    @DisplayName("Host and category listings")
    class Listings {

        @Test
        @DisplayName("each category shows its latest snapshot and its last attempt of any outcome")
        void categoriesShowLatestSnapshotAndLastAttempt() {
            long v1 = success(hobs, DAY, version(269, 262));
            long blocked = failure(hobs, DAY.plusSeconds(60), ScrapeOutcome.BLOCKED, 403);

            List<CategoryDto> listed = queries.categoriesOfHost(host.getName());

            assertThat(listed).extracting(CategoryDto::id).containsExactly(hobs.getId(), coffee.getId());
            CategoryDto first = listed.getFirst();
            assertThat(first.host()).isEqualTo(host.getName());
            assertThat(first.url()).isEqualTo(hobs.getUrl());
            assertThat(first.active()).isTrue();
            assertThat(first.latestSnapshot().snapshotId()).isEqualTo(v1);
            assertThat(first.latestSnapshot().scrapedAt()).isEqualTo(DAY);
            assertThat(first.lastScrape().id()).isEqualTo(blocked);
            assertThat(first.lastScrape().outcome()).isEqualTo(ScrapeOutcome.BLOCKED);
            assertThat(first.lastScrape().httpStatus()).isEqualTo(403);
            assertThat(first.lastScrape().filterCount()).isNull();
            CategoryDto neverScraped = listed.get(1);
            assertThat(neverScraped.latestSnapshot()).isNull();
            assertThat(neverScraped.lastScrape()).isNull();
        }

        @Test
        void lastAttemptIsTheSnapshotWhenTheLatestRunSucceeded() {
            failure(hobs, DAY, ScrapeOutcome.NETWORK_ERROR, null);
            long v1 = success(hobs, DAY.plusSeconds(60), version(269, 262));

            CategoryDto listed = queries.categoriesOfHost(host.getName()).getFirst();

            assertThat(listed.lastScrape().id()).isEqualTo(v1);
            assertThat(listed.lastScrape().outcome()).isEqualTo(ScrapeOutcome.SUCCESS);
            assertThat(listed.lastScrape().filterCount()).isEqualTo(2);
        }

        @Test
        void hostLookupIgnoresCase() {
            assertThat(queries.categoriesOfHost(host.getName().toUpperCase(Locale.ROOT))).hasSize(2);
        }

        @Test
        @DisplayName("unknown host is HOST_NOT_FOUND")
        void unknownHostIsNotFound() {
            assertThatThrownBy(() -> queries.categoriesOfHost("unknown.invalid"))
                    .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.code()).isEqualTo("HOST_NOT_FOUND"));
        }

        @Test
        @DisplayName("hosts are sorted by name with their retailer and number of active categories")
        void hostsListActiveCategoryCounts() {
            HostEntity retired = data.host("zz-" + host.getName(), "mediamarkt");
            CategoryEntity old = data.category(retired, "/pl/category/old.html");
            transactions.executeWithoutResult(status -> categories.findById(old.getId()).orElseThrow().deactivate());
            transactions.executeWithoutResult(status -> categories.findById(coffee.getId()).orElseThrow().deactivate());

            List<HostDto> listed = queries.hosts();

            List<String> names = listed.stream().map(HostDto::host).toList();
            assertThat(names.indexOf(host.getName())).isNotNegative().isLessThan(names.indexOf(retired.getName()));
            assertThat(listed).filteredOn(dto -> dto.host().equals(host.getName())).singleElement()
                    .satisfies(dto -> {
                        assertThat(dto.retailer()).isEqualTo("mediaexpert");
                        assertThat(dto.active()).isTrue();
                        assertThat(dto.categoryCount()).isEqualTo(1);
                    });
            assertThat(listed).filteredOn(dto -> dto.host().equals(retired.getName())).singleElement()
                    .satisfies(dto -> {
                        assertThat(dto.active()).isFalse();
                        assertThat(dto.categoryCount()).isZero();
                    });
        }

        @Test
        void inactiveCategoryStaysListedWithItsHistory() {
            long v1 = success(coffee, DAY, version(1, 1));
            transactions.executeWithoutResult(status -> categories.findById(coffee.getId()).orElseThrow().deactivate());

            CategoryDto listed = queries.categoriesOfHost(host.getName()).get(1);

            assertThat(listed.active()).isFalse();
            assertThat(listed.latestSnapshot().snapshotId()).isEqualTo(v1);
            assertThat(queries.latestFilters(coffee.getId()).snapshotId()).isEqualTo(v1);
        }
    }

    @Nested
    @DisplayName("Manual trigger guard")
    class TriggerGuard {

        @Test
        void activeCategoryMayBeScraped() {
            queries.requireScrapableCategory(hobs.getId());
        }

        @Test
        void inactiveCategoryIsAConflict() {
            transactions.executeWithoutResult(status -> categories.findById(hobs.getId()).orElseThrow().deactivate());

            assertThatThrownBy(() -> queries.requireScrapableCategory(hobs.getId()))
                    .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("CATEGORY_INACTIVE"));
        }

        @Test
        void unknownCategoryIsNotFound() {
            assertThatThrownBy(() -> queries.requireScrapableCategory(-5L))
                    .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.code()).isEqualTo("CATEGORY_NOT_FOUND"));
        }
    }
}
