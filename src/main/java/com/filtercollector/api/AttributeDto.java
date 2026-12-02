package com.filtercollector.api;

import com.filtercollector.persistence.FilterAttributeEntity;

public record AttributeDto(int position, String value, Integer productCount) {

    static AttributeDto from(FilterAttributeEntity attribute) {
        return new AttributeDto(attribute.getPosition(), attribute.getValue(), attribute.getProductCount());
    }
}
