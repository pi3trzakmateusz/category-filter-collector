package com.filtercollector.scraping;

import java.math.BigDecimal;
import java.util.List;

public record ExtractedFilter(String name, FilterType type, String unit,
                              BigDecimal minValue, BigDecimal maxValue, List<ExtractedAttribute> attributes) {

    public ExtractedFilter {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Filter name must not be blank");
        }
        if (type == null) {
            throw new IllegalArgumentException("Filter type is required for filter " + name);
        }
        attributes = List.copyOf(attributes);
        if (type == FilterType.LIST && (minValue != null || maxValue != null)) {
            throw new IllegalArgumentException("List filter " + name + " cannot have range bounds");
        }
        if (type == FilterType.RANGE && !attributes.isEmpty()) {
            throw new IllegalArgumentException("Range filter " + name + " cannot have attributes");
        }
    }

    public static ExtractedFilter list(String name, String unit, List<ExtractedAttribute> attributes) {
        return new ExtractedFilter(name, FilterType.LIST, unit, null, null, attributes);
    }

    public static ExtractedFilter range(String name, String unit, BigDecimal minValue, BigDecimal maxValue) {
        return new ExtractedFilter(name, FilterType.RANGE, unit, minValue, maxValue, List.of());
    }
}
