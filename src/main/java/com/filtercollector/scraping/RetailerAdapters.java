package com.filtercollector.scraping;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

@Component
public class RetailerAdapters {

    private final Map<String, RetailerAdapter> adaptersById;

    public RetailerAdapters(List<RetailerAdapter> adapters) {
        Map<String, RetailerAdapter> byId = new LinkedHashMap<>();
        for (RetailerAdapter adapter : adapters) {
            RetailerAdapter previous = byId.putIfAbsent(adapter.retailerId(), adapter);
            if (previous != null) {
                throw new IllegalStateException("Retailer id '%s' is claimed by both %s and %s".formatted(
                        adapter.retailerId(), previous.getClass().getName(), adapter.getClass().getName()));
            }
        }
        this.adaptersById = Collections.unmodifiableMap(byId);
    }

    public boolean supports(String retailerId) {
        return adaptersById.containsKey(retailerId);
    }

    public Set<String> retailerIds() {
        return adaptersById.keySet();
    }

    public RetailerAdapter get(String retailerId) {
        RetailerAdapter adapter = adaptersById.get(retailerId);
        if (adapter == null) {
            throw new IllegalStateException("No adapter for retailer '%s'; known: %s".formatted(retailerId, retailerIds()));
        }
        return adapter;
    }
}
