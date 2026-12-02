package com.filtercollector.support;

import java.time.Instant;
import java.util.UUID;

import com.filtercollector.persistence.CategoryEntity;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.HostEntity;
import com.filtercollector.persistence.HostRepository;

public final class TestData {

    private final HostRepository hosts;
    private final CategoryRepository categories;

    public TestData(HostRepository hosts, CategoryRepository categories) {
        this.hosts = hosts;
        this.categories = categories;
    }

    public static String uniqueHost(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + ".invalid";
    }

    public HostEntity host(String name, String retailer) {
        return hosts.save(new HostEntity(name, retailer, Instant.parse("2026-11-01T00:00:00Z")));
    }

    public CategoryEntity category(HostEntity host, String path) {
        return categories.save(new CategoryEntity(host, "https://" + host.getName() + path,
                Instant.parse("2026-11-01T00:00:00Z")));
    }
}
