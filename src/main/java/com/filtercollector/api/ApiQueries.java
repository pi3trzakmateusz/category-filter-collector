package com.filtercollector.api;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.filtercollector.persistence.CategoryEntity;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.HostEntity;
import com.filtercollector.persistence.HostRepository;
import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.ScrapeFilterRepository;
import com.filtercollector.persistence.ScrapeRepository;
import com.filtercollector.scraping.ScrapeOutcome;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ApiQueries {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("finishedAt"), Sort.Order.desc("id"));

    private final HostRepository hosts;
    private final CategoryRepository categories;
    private final ScrapeRepository scrapes;
    private final ScrapeFilterRepository scrapeFilters;

    public ApiQueries(HostRepository hosts, CategoryRepository categories, ScrapeRepository scrapes,
                      ScrapeFilterRepository scrapeFilters) {
        this.hosts = hosts;
        this.categories = categories;
        this.scrapes = scrapes;
        this.scrapeFilters = scrapeFilters;
    }

    public List<HostDto> hosts() {
        return hosts.findAllSummaries().stream()
                .map(host -> new HostDto(host.name(), host.retailer(), host.activeCategoryCount() > 0,
                        host.activeCategoryCount()))
                .toList();
    }

    public List<CategoryDto> categoriesOfHost(String hostName) {
        HostEntity host = hosts.findByName(hostName.toLowerCase(Locale.ROOT))
                .orElseThrow(() -> NotFoundException.host(hostName));
        Map<Long, ScrapeEntity> lastScrapes = byCategoryId(scrapes.findLatestPerCategoryOfHost(host.getId()));
        Map<Long, ScrapeEntity> latestSnapshots = byCategoryId(scrapes.findLatestSuccessPerCategoryOfHost(host.getId()));
        return categories.findByHostIdOrderByIdAsc(host.getId()).stream()
                .map(category -> toCategoryDto(host, category,
                        latestSnapshots.get(category.getId()), lastScrapes.get(category.getId())))
                .toList();
    }

    private static CategoryDto toCategoryDto(HostEntity host, CategoryEntity category,
                                             ScrapeEntity latestSnapshot, ScrapeEntity lastScrape) {
        return new CategoryDto(category.getId(), host.getName(), category.getUrl(), category.isActive(),
                latestSnapshot == null ? null : SnapshotSummaryDto.from(latestSnapshot),
                lastScrape == null ? null : ScrapeDto.from(lastScrape));
    }

    public CategoryFiltersDto latestFilters(long categoryId) {
        CategoryEntity category = categoryWithHost(categoryId);
        ScrapeEntity snapshot = scrapes
                .findFirstByCategoryIdAndOutcomeOrderByFinishedAtDescIdDesc(categoryId, ScrapeOutcome.SUCCESS)
                .orElseThrow(() -> NotFoundException.noSuccessfulSnapshot(categoryId));
        return filtersOf(category, snapshot);
    }

    public CategoryFiltersDto snapshotFilters(long categoryId, long snapshotId) {
        CategoryEntity category = categoryWithHost(categoryId);
        ScrapeEntity snapshot = scrapes.findByIdAndCategoryIdAndOutcome(snapshotId, categoryId, ScrapeOutcome.SUCCESS)
                .orElseThrow(() -> NotFoundException.snapshot(categoryId, snapshotId));
        return filtersOf(category, snapshot);
    }

    public SnapshotPageDto snapshots(long categoryId, int page, int size) {
        if (!categories.existsById(categoryId)) {
            throw NotFoundException.category(categoryId);
        }
        Page<ScrapeEntity> result = scrapes.findByCategoryIdAndOutcome(
                categoryId, ScrapeOutcome.SUCCESS, PageRequest.of(page, size, NEWEST_FIRST));
        return new SnapshotPageDto(result.map(SnapshotSummaryDto::from).getContent(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    public void requireScrapableCategory(long categoryId) {
        CategoryEntity category = categories.findById(categoryId)
                .orElseThrow(() -> NotFoundException.category(categoryId));
        if (!category.isActive()) {
            throw ConflictException.inactiveCategory(categoryId);
        }
    }

    private CategoryEntity categoryWithHost(long categoryId) {
        return categories.findWithHostById(categoryId).orElseThrow(() -> NotFoundException.category(categoryId));
    }

    private CategoryFiltersDto filtersOf(CategoryEntity category, ScrapeEntity snapshot) {
        List<FilterDto> filters = scrapeFilters.findWithAttributesByScrapeId(snapshot.getId()).stream()
                .map(FilterDto::from)
                .toList();
        return new CategoryFiltersDto(category.getId(), category.getHost().getName(), category.getUrl(),
                snapshot.getId(), snapshot.getFinishedAt(), filters);
    }

    private static Map<Long, ScrapeEntity> byCategoryId(List<ScrapeEntity> scrapes) {
        return scrapes.stream().collect(Collectors.toMap(scrape -> scrape.getCategory().getId(), Function.identity()));
    }
}
