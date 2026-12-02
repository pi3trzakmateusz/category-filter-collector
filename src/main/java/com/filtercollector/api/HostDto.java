package com.filtercollector.api;

public record HostDto(String host, String retailer, boolean active, long categoryCount) {
}
