package com.filtercollector.api;

import java.util.List;

public record SnapshotPageDto(List<SnapshotSummaryDto> items, int page, int size, long totalItems, int totalPages) {
}
