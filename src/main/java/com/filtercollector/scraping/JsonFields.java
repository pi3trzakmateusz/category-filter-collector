package com.filtercollector.scraping;

import tools.jackson.databind.JsonNode;

public final class JsonFields {

    private JsonFields() {
    }

    public static JsonNode requireObject(JsonNode node, String what) {
        if (node == null || !node.isObject()) {
            throw ScrapeException.unrecognisedStructure(what + " is not a JSON object");
        }
        return node;
    }

    public static JsonNode requireArray(JsonNode parent, String field, String what) {
        JsonNode value = parent.get(field);
        if (value == null || !value.isArray()) {
            throw ScrapeException.unrecognisedStructure(what + " has no '" + field + "' array");
        }
        return value;
    }

    public static String requireString(JsonNode parent, String field, String what) {
        JsonNode value = parent.get(field);
        if (value == null || !value.isString()) {
            throw ScrapeException.unrecognisedStructure(what + " has no '" + field + "' string");
        }
        return value.stringValue();
    }

    public static String requireName(JsonNode parent, String field, String what) {
        return Names.requireNonBlank(requireString(parent, field, what), "'" + field + "' of " + what);
    }

    public static Integer optionalCount(JsonNode parent, String field, String what) {
        JsonNode value = parent.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
            throw ScrapeException.unrecognisedStructure(
                    what + " has '" + field + "' that is not a non-negative integer: " + value);
        }
        return value.intValue();
    }

    public static boolean optionalBoolean(JsonNode parent, String field, boolean defaultValue, String what) {
        JsonNode value = parent.get(field);
        if (value == null || value.isNull()) {
            return defaultValue;
        }
        if (!value.isBoolean()) {
            throw ScrapeException.unrecognisedStructure(what + " has '" + field + "' that is not a boolean");
        }
        return value.booleanValue();
    }
}
