package com.filtercollector.collection;

import java.time.Instant;
import java.util.List;

import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.FilterAttributeEntity;
import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.ScrapeFilterEntity;
import com.filtercollector.persistence.ScrapeRepository;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.ScrapeOutcome;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class SnapshotWriter {

    private final CategoryRepository categories;
    private final ScrapeRepository scrapes;

    public SnapshotWriter(CategoryRepository categories, ScrapeRepository scrapes) {
        this.categories = categories;
        this.scrapes = scrapes;
    }

    @Transactional
    public ScrapeEntity saveSuccess(long categoryId, TriggerType trigger, Instant startedAt, Instant finishedAt,
                                    List<ExtractedFilter> filters) {
        ScrapeEntity scrape = ScrapeEntity.success(
                categories.getReferenceById(categoryId), trigger, startedAt, finishedAt, filters.size());
        for (int i = 0; i < filters.size(); i++) {
            scrape.addFilter(toEntity(scrape, i + 1, filters.get(i)));
        }
        return scrapes.save(scrape);
    }

    @Transactional
    public ScrapeEntity saveFailure(long categoryId, TriggerType trigger, Instant startedAt, Instant finishedAt,
                                    ScrapeOutcome outcome, Integer httpStatus, String message) {
        return scrapes.save(ScrapeEntity.failure(
                categories.getReferenceById(categoryId), trigger, startedAt, finishedAt, outcome, httpStatus, message));
    }

    private static ScrapeFilterEntity toEntity(ScrapeEntity scrape, int position, ExtractedFilter extracted) {
        ScrapeFilterEntity filter = new ScrapeFilterEntity(scrape, position, extracted.name(), extracted.type(),
                extracted.unit(), extracted.minValue(), extracted.maxValue());
        List<ExtractedAttribute> attributes = extracted.attributes();
        for (int i = 0; i < attributes.size(); i++) {
            ExtractedAttribute attribute = attributes.get(i);
            filter.addAttribute(new FilterAttributeEntity(filter, i + 1, attribute.value(), attribute.productCount()));
        }
        return filter;
    }
}
