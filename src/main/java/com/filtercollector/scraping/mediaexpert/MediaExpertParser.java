package com.filtercollector.scraping.mediaexpert;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.JsonFields;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.select.Elements;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class MediaExpertParser {

    private static final String FILTER_STATE_KEY = "Product:NewFilterServiceState.state";
    private static final Pattern STATE_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public String stateId(String html) {
        Document document = Jsoup.parse(html);
        if (document.getElementById("filtersBox") == null) {
            throw new ScrapeException(ScrapeOutcome.NOT_A_LISTING_PAGE,
                    "Page has no #filtersBox, so it is not a product listing");
        }
        Elements scripts = document.select("script#state[type=ssr-state]");
        if (scripts.size() != 1) {
            throw ScrapeException.unrecognisedStructure(
                    "Expected exactly one script#state[type=ssr-state], found " + scripts.size());
        }
        String id = scripts.first().data().strip();
        if (!STATE_ID.matcher(id).matches()) {
            throw ScrapeException.unrecognisedStructure("The ssr-state script does not hold a plain state id");
        }
        return id;
    }

    public List<ExtractedFilter> parseState(String json) {
        JsonNode filters = JsonFields.requireArray(filterState(json), "filters", FILTER_STATE_KEY);
        List<ExtractedFilter> regular = new ArrayList<>();
        List<ExtractedFilter> optional = new ArrayList<>();
        for (int i = 0; i < filters.size(); i++) {
            String what = "filter " + (i + 1);
            JsonNode filter = JsonFields.requireObject(filters.get(i), what);
            if (JsonFields.optionalBoolean(filter, "hidden", false, what)) {
                continue;
            }
            ExtractedFilter extracted = toFilter(filter, what);
            if (JsonFields.optionalBoolean(filter, "optional", false, what)) {
                optional.add(extracted);
            } else {
                regular.add(extracted);
            }
        }
        regular.addAll(optional);
        return regular;
    }

    private JsonNode filterState(String json) {
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (JacksonException e) {
            throw new ScrapeException(ScrapeOutcome.UNRECOGNISED_STRUCTURE,
                    "State document is not valid JSON: " + e.getOriginalMessage(), null, e);
        }
        JsonFields.requireObject(root, "State document");
        return JsonFields.requireObject(root.get(FILTER_STATE_KEY), FILTER_STATE_KEY);
    }

    private static ExtractedFilter toFilter(JsonNode filter, String what) {
        String name = JsonFields.requireName(filter, "name", what);
        boolean showCounts = JsonFields.optionalBoolean(filter, "show_product_count", true, what);
        JsonNode values = JsonFields.requireArray(filter, "filter_value", what);
        List<ExtractedAttribute> attributes = new ArrayList<>(values.size());
        for (int i = 0; i < values.size(); i++) {
            String valueWhat = "value " + (i + 1) + " of " + what;
            JsonNode value = JsonFields.requireObject(values.get(i), valueWhat);
            String valueName = JsonFields.requireName(value, "name", valueWhat);
            Integer count = showCounts ? JsonFields.optionalCount(value, "product_count", valueWhat) : null;
            attributes.add(new ExtractedAttribute(valueName, count));
        }
        return ExtractedFilter.list(name, null, attributes);
    }
}
