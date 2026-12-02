package com.filtercollector.scraping;

public record ExtractedAttribute(String value, Integer productCount) {

    public ExtractedAttribute {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Attribute value must not be blank");
        }
        if (productCount != null && productCount < 0) {
            throw new IllegalArgumentException("Product count must not be negative, got " + productCount);
        }
    }
}
