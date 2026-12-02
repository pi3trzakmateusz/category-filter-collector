package com.filtercollector.api;

import java.time.Instant;

import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.TriggerType;

public record SnapshotSummaryDto(long snapshotId, Instant scrapedAt, TriggerType trigger, int filterCount) {

    static SnapshotSummaryDto from(ScrapeEntity snapshot) {
        return new SnapshotSummaryDto(snapshot.getId(), snapshot.getFinishedAt(), snapshot.getTriggerType(),
                snapshot.getFilterCount());
    }
}
