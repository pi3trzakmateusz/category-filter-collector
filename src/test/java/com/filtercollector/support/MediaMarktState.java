package com.filtercollector.support;

import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

public final class MediaMarktState {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final ObjectNode root;

    private MediaMarktState(ObjectNode root) {
        this.root = root;
    }

    public static MediaMarktState fromFixture(String categoryV4JsonFile) {
        return new MediaMarktState((ObjectNode) MAPPER.readTree(Fixtures.read("mediamarkt/" + categoryV4JsonFile)));
    }

    public static MediaMarktState coffeeMachines() {
        return fromFixture("ekspresy-cisnieniowe-25687.categoryV4.json");
    }

    public ObjectNode root() {
        return root;
    }

    public ObjectNode rootQuery() {
        return (ObjectNode) root.get("apolloState").get("ROOT_QUERY");
    }

    public String categoryKey() {
        return rootQuery().propertyNames().stream()
                .filter(key -> key.startsWith("categoryV4:"))
                .findFirst()
                .orElseThrow();
    }

    public ObjectNode category() {
        return (ObjectNode) rootQuery().get(categoryKey());
    }

    public ArrayNode facets() {
        return (ArrayNode) category().get("facets");
    }

    public ObjectNode facet(String name) {
        for (JsonNode facet : facets()) {
            if (name.equals(facet.get("name").stringValue())) {
                return (ObjectNode) facet;
            }
        }
        throw new IllegalArgumentException("No facet " + name);
    }

    public ObjectNode element(String facetName, int index) {
        return (ObjectNode) facet(facetName).get("elements").get(index);
    }

    public MediaMarktState keepOnlyFacets(String... names) {
        Set<String> keep = Set.of(names);
        ArrayNode kept = MAPPER.createArrayNode();
        for (JsonNode facet : facets()) {
            if (keep.contains(facet.get("name").stringValue())) {
                kept.add(facet);
            }
        }
        category().set("facets", kept);
        return this;
    }

    public String toJson() {
        return MAPPER.writeValueAsString(root);
    }

    public String toPage() {
        return Fixtures.preloadedStatePage(toJson());
    }
}
