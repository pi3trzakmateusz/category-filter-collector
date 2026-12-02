package com.filtercollector.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/hosts")
public class HostController {

    private final ApiQueries queries;

    public HostController(ApiQueries queries) {
        this.queries = queries;
    }

    @GetMapping
    public List<HostDto> hosts() {
        return queries.hosts();
    }

    @GetMapping("/{host}/categories")
    public List<CategoryDto> categories(@PathVariable String host) {
        return queries.categoriesOfHost(host);
    }
}
