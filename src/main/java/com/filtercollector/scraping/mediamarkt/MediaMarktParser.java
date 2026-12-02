package com.filtercollector.scraping.mediamarkt;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.JsonFields;
import com.filtercollector.scraping.Names;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class MediaMarktParser {

    private static final Logger log = LoggerFactory.getLogger(MediaMarktParser.class);

    private static final String STATE_VARIABLE = "window.__PRELOADED_STATE__";
    private static final String CATEGORY_KEY_PREFIX = "categoryV4:";
    private static final int SUSPECTED_VALUE_LIST_CAP = 200;

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public List<ExtractedFilter> parse(String html) {
        JsonNode category = categoryResult(readState(stateLiteral(html)));
        JsonNode facets = JsonFields.requireArray(category, "facets", "categoryV4");
        List<ExtractedFilter> filters = new ArrayList<>(facets.size());
        for (int i = 0; i < facets.size(); i++) {
            toFilter(facets.get(i), i + 1).ifPresent(filters::add);
        }
        return filters;
    }

    private static String stateLiteral(String html) {
        List<String> scripts = Jsoup.parse(html).select("script").stream()
                .map(Element::data)
                .map(String::stripLeading)
                .filter(data -> data.startsWith(STATE_VARIABLE))
                .toList();
        if (scripts.size() != 1) {
            throw ScrapeException.unrecognisedStructure(
                    "Expected exactly one " + STATE_VARIABLE + " script, found " + scripts.size());
        }
        String assignment = scripts.getFirst().substring(STATE_VARIABLE.length()).stripLeading();
        if (!assignment.startsWith("=")) {
            throw ScrapeException.unrecognisedStructure(STATE_VARIABLE + " script is not an assignment");
        }
        String literal = assignment.substring(1).strip();
        return literal.endsWith(";") ? literal.substring(0, literal.length() - 1) : literal;
    }

    private JsonNode readState(String literal) {
        try {
            return JsonFields.requireObject(mapper.readTree(JsUndefined.toNull(literal)), STATE_VARIABLE);
        } catch (JacksonException e) {
            throw new ScrapeException(ScrapeOutcome.UNRECOGNISED_STRUCTURE,
                    STATE_VARIABLE + " is not valid JSON: " + e.getOriginalMessage(), null, e);
        }
    }

    private static JsonNode categoryResult(JsonNode state) {
        JsonNode rootQuery = state.path("apolloState").path("ROOT_QUERY");
        JsonFields.requireObject(rootQuery, "apolloState.ROOT_QUERY");
        List<String> keys = rootQuery.propertyNames().stream()
                .filter(key -> key.startsWith(CATEGORY_KEY_PREFIX))
                .toList();
        if (keys.size() != 1) {
            throw ScrapeException.unrecognisedStructure(
                    "Expected exactly one " + CATEGORY_KEY_PREFIX + " entry in ROOT_QUERY, found " + keys.size());
        }
        JsonNode category = JsonFields.requireObject(rootQuery.get(keys.getFirst()), "categoryV4 entry");
        JsonNode meta = category.get("meta");
        if (meta == null || !meta.isObject()) {
            throw ScrapeException.unrecognisedStructure("categoryV4 has no meta object, so it is not a category listing");
        }
        JsonFields.requireName(meta, "categoryName", "categoryV4 meta");
        return category;
    }

    private Optional<ExtractedFilter> toFilter(JsonNode facet, int index) {
        String what = "facet " + index;
        JsonFields.requireObject(facet, what);
        String name = JsonFields.requireName(facet, "name", what);
        String style = JsonFields.requireString(facet, "filterStyle", what);
        String unit = unit(facet, what);
        return switch (style) {
            case "TREE" -> Optional.empty();
            case "SLIDER" -> Optional.of(rangeFilter(facet, name, unit, what));
            case "MULTISELECT", "INTERVAL" -> Optional.of(ExtractedFilter.list(name, unit, attributes(facet, name, what)));
            default -> throw ScrapeException.unrecognisedStructure(what + " (" + name + ") has unknown filterStyle " + style);
        };
    }

    private static String unit(JsonNode facet, String what) {
        JsonNode unit = facet.get("unit");
        if (unit == null || unit.isNull()) {
            return null;
        }
        if (!unit.isString()) {
            throw ScrapeException.unrecognisedStructure(what + " has a 'unit' that is not a string");
        }
        String trimmed = Names.trim(unit.stringValue());
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static ExtractedFilter rangeFilter(JsonNode facet, String name, String unit, String what) {
        JsonNode elements = JsonFields.requireArray(facet, "elements", what);
        if (elements.size() > 1) {
            throw ScrapeException.unrecognisedStructure(
                    what + " (" + name + ") is a slider with " + elements.size() + " elements, expected at most one");
        }
        if (elements.isEmpty()) {
            return ExtractedFilter.range(name, unit, null, null);
        }
        JsonNode element = JsonFields.requireObject(elements.get(0), "slider element of " + what);
        return ExtractedFilter.range(name, unit,
                bound(element, "absoluteMinValue", what), bound(element, "absoluteMaxValue", what));
    }

    private static BigDecimal bound(JsonNode element, String field, String what) {
        JsonNode value = element.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            throw ScrapeException.unrecognisedStructure(what + " has '" + field + "' that is not a number");
        }
        return value.decimalValue();
    }

    private static List<ExtractedAttribute> attributes(JsonNode facet, String name, String what) {
        JsonNode elements = JsonFields.requireArray(facet, "elements", what);
        List<ExtractedAttribute> attributes = new ArrayList<>(elements.size());
        for (int i = 0; i < elements.size(); i++) {
            String elementWhat = "element " + (i + 1) + " of " + what;
            JsonNode element = JsonFields.requireObject(elements.get(i), elementWhat);
            attributes.add(new ExtractedAttribute(
                    JsonFields.requireName(element, "name", elementWhat),
                    JsonFields.optionalCount(element, "totalProducts", elementWhat)));
        }
        if (attributes.size() == SUSPECTED_VALUE_LIST_CAP) {
            log.warn("Facet '{}' has exactly {} values; the retailer may cap this list", name, SUSPECTED_VALUE_LIST_CAP);
        }
        return attributes;
    }
}
