package com.filtercollector.support;

import java.util.List;

import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;

public final class Filters {

    private Filters() {
    }

    public static List<String> names(List<ExtractedFilter> filters) {
        return filters.stream().map(ExtractedFilter::name).toList();
    }

    public static ExtractedFilter named(List<ExtractedFilter> filters, String name) {
        return filters.stream()
                .filter(filter -> filter.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No filter named " + name + " in " + names(filters)));
    }

    public static List<String> values(ExtractedFilter filter) {
        return filter.attributes().stream().map(ExtractedAttribute::value).toList();
    }

    public static List<Integer> counts(ExtractedFilter filter) {
        return filter.attributes().stream().map(ExtractedAttribute::productCount).toList();
    }
}
