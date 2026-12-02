package com.filtercollector.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.filtercollector.scraping.FilterType;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.support.Entities;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Only a successful scrape is a snapshot that owns filters")
class ScrapeEntityTest {

    private static final Instant AT = Instant.parse("2026-12-02T03:00:00Z");

    @Test
    void failureCannotBeRecordedWithTheSuccessOutcome() {
        assertThatThrownBy(() -> Entities.failure(TriggerType.MANUAL, AT, AT, ScrapeOutcome.SUCCESS, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void failedScrapeCannotOwnFilters() {
        ScrapeEntity blocked = Entities.failure(TriggerType.SCHEDULED, AT, AT, ScrapeOutcome.BLOCKED, 403, "challenge");

        assertThatThrownBy(() -> blocked.addFilter(new ScrapeFilterEntity(blocked, 1, "Marka", FilterType.LIST, null, null, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(blocked.getFilterCount()).isNull();
    }

    @Test
    void filtersOfASnapshotCannotBeChangedThroughTheGetter() {
        ScrapeEntity snapshot = Entities.success(TriggerType.MANUAL, AT, AT, 1);
        snapshot.addFilter(new ScrapeFilterEntity(snapshot, 1, "Marka", FilterType.LIST, null, null, null));

        assertThatThrownBy(() -> snapshot.getFilters().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(snapshot.getFilters()).hasSize(1);
    }
}
