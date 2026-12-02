package com.filtercollector.api;

import java.net.URI;

import com.filtercollector.collection.ScrapeService;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ScrapeOutcome;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/categories/{categoryId}")
public class CategoryController {

    private static final int MAX_PAGE = 1_000_000;

    private final ApiQueries queries;
    private final ScrapeService scrapeService;

    public CategoryController(ApiQueries queries, ScrapeService scrapeService) {
        this.queries = queries;
        this.scrapeService = scrapeService;
    }

    @GetMapping("/filters")
    public CategoryFiltersDto latestFilters(@PathVariable long categoryId) {
        return queries.latestFilters(categoryId);
    }

    @GetMapping("/snapshots")
    public SnapshotPageDto snapshots(@PathVariable long categoryId,
                                     @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
                                     @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.snapshots(categoryId, page, size);
    }

    @GetMapping("/snapshots/{snapshotId}/filters")
    public CategoryFiltersDto snapshotFilters(@PathVariable long categoryId, @PathVariable long snapshotId) {
        return queries.snapshotFilters(categoryId, snapshotId);
    }

    @PostMapping("/scrapes")
    public ResponseEntity<ScrapeDto> scrape(@PathVariable long categoryId) {
        queries.requireScrapableCategory(categoryId);
        ScrapeDto recorded = ScrapeDto.from(scrapeService.scrape(categoryId, TriggerType.MANUAL));
        ResponseEntity.BodyBuilder created = ResponseEntity.status(HttpStatus.CREATED);
        if (recorded.outcome() == ScrapeOutcome.SUCCESS) {
            created.location(URI.create(
                    "/api/v1/categories/%d/snapshots/%d/filters".formatted(categoryId, recorded.id())));
        }
        return created.body(recorded);
    }
}
