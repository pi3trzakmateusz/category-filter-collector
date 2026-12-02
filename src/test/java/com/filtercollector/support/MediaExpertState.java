package com.filtercollector.support;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

public final class MediaExpertState {

    public static final String FILTER_STATE_KEY = "Product:NewFilterServiceState.state";

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final ObjectNode root;

    private MediaExpertState(ObjectNode root) {
        this.root = root;
    }

    public static MediaExpertState fromFixture(String file) {
        return new MediaExpertState((ObjectNode) MAPPER.readTree(Fixtures.read("mediaexpert/" + file)));
    }

    public static MediaExpertState hobs() {
        return fromFixture("plyty-do-zabudowy.filter-state.json");
    }

    public ObjectNode root() {
        return root;
    }

    public ObjectNode state() {
        return (ObjectNode) root.get(FILTER_STATE_KEY);
    }

    public ArrayNode filters() {
        return (ArrayNode) state().get("filters");
    }

    public ObjectNode filter(String name) {
        for (JsonNode filter : filters()) {
            if (name.equals(filter.get("name").stringValue())) {
                return (ObjectNode) filter;
            }
        }
        throw new IllegalArgumentException("No filter " + name);
    }

    public ObjectNode value(String filterName, int index) {
        return (ObjectNode) filter(filterName).get("filter_value").get(index);
    }

    public String toJson() {
        return MAPPER.writeValueAsString(root);
    }
}
