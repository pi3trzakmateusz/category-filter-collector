package com.filtercollector.api;

import java.time.Instant;
import java.util.List;

public record CategoryFiltersDto(long categoryId, String host, String url, long snapshotId, Instant scrapedAt,
                                 List<FilterDto> filters) {
}
