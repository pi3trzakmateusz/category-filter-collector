package com.filtercollector.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.filtercollector.scraping.ScrapeOutcome;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "scrape")
public class ScrapeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private CategoryEntity category;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 16)
    private TriggerType triggerType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ScrapeOutcome outcome;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at", nullable = false)
    private Instant finishedAt;

    @Column(name = "http_status")
    private Integer httpStatus;

    @Column(length = 1000)
    private String message;

    @Column(name = "filter_count")
    private Integer filterCount;

    @OneToMany(mappedBy = "scrape", cascade = CascadeType.PERSIST)
    @OrderBy("position")
    private List<ScrapeFilterEntity> filters = new ArrayList<>();

    protected ScrapeEntity() {
    }

    private ScrapeEntity(CategoryEntity category, TriggerType triggerType, ScrapeOutcome outcome,
                         Instant startedAt, Instant finishedAt, Integer httpStatus, String message, Integer filterCount) {
        this.category = category;
        this.triggerType = triggerType;
        this.outcome = outcome;
        this.startedAt = startedAt;
        this.finishedAt = finishedAt;
        this.httpStatus = httpStatus;
        this.message = message;
        this.filterCount = filterCount;
    }

    public static ScrapeEntity success(CategoryEntity category, TriggerType triggerType,
                                       Instant startedAt, Instant finishedAt, int filterCount) {
        return new ScrapeEntity(category, triggerType, ScrapeOutcome.SUCCESS, startedAt, finishedAt, null, null, filterCount);
    }

    public static ScrapeEntity failure(CategoryEntity category, TriggerType triggerType, Instant startedAt,
                                       Instant finishedAt, ScrapeOutcome outcome, Integer httpStatus, String message) {
        if (outcome == ScrapeOutcome.SUCCESS) {
            throw new IllegalArgumentException("A failure needs a failure outcome");
        }
        return new ScrapeEntity(category, triggerType, outcome, startedAt, finishedAt, httpStatus, message, null);
    }

    public void addFilter(ScrapeFilterEntity filter) {
        if (outcome != ScrapeOutcome.SUCCESS) {
            throw new IllegalStateException("Only a successful scrape owns filters");
        }
        filters.add(filter);
    }

    public Long getId() {
        return id;
    }

    public CategoryEntity getCategory() {
        return category;
    }

    public TriggerType getTriggerType() {
        return triggerType;
    }

    public ScrapeOutcome getOutcome() {
        return outcome;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public String getMessage() {
        return message;
    }

    public Integer getFilterCount() {
        return filterCount;
    }

    public List<ScrapeFilterEntity> getFilters() {
        return List.copyOf(filters);
    }
}
