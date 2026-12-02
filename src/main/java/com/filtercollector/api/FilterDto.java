package com.filtercollector.api;

import java.math.BigDecimal;
import java.util.List;

import com.filtercollector.persistence.ScrapeFilterEntity;
import com.filtercollector.scraping.FilterType;

public record FilterDto(int position, String name, FilterType type, String unit, BigDecimal minValue,
                        BigDecimal maxValue, List<AttributeDto> attributes) {

    static FilterDto from(ScrapeFilterEntity filter) {
        return new FilterDto(filter.getPosition(), filter.getName(), filter.getType(), filter.getUnit(),
                filter.getMinValue(), filter.getMaxValue(),
                filter.getAttributes().stream().map(AttributeDto::from).toList());
    }
}
