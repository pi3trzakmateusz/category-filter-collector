package com.filtercollector.scraping.mediamarkt;

import static com.filtercollector.support.Filters.counts;
import static com.filtercollector.support.Filters.named;
import static com.filtercollector.support.Filters.names;
import static com.filtercollector.support.Filters.values;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.FilterType;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.support.Fixtures;
import com.filtercollector.support.MediaMarktState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class MediaMarktParserTest {

    private static final String COFFEE_PAGE = "mediamarkt/ekspresy-cisnieniowe-25687.preloaded-state-excerpt.html";
    private static final String HOBS_PAGE = "mediamarkt/plyty-do-zabudowy-25767.preloaded-state-excerpt.html";
    private static final String NOT_FOUND_PAGE = "mediamarkt/not-found-404.preloaded-state-excerpt.html";

    private static final List<String> COFFEE_FILTERS = List.of(
            "Promocje i oferty MediaMarkt", "Cena", "Marka", "Dostępność", "Ocena klienta", "Rodzaj kawy",
            "Cechy szczególne", "Zasilanie", "Kolor dominujący", "Kolor", "Sprzedawca", "Moc maksymalna",
            "Współpraca ze SmartHome", "Szerokość wnęki", "Liczba kubków", "Głębokość",
            "Pojemność zbiornika na wodę", "Rozwiązania AI", "Funkcje AI", "Stan produktu");

    private static final List<String> HOBS_FILTERS = List.of(
            "Promocje i oferty MediaMarkt", "Cena", "Marka", "Dostępność", "Ocena klienta", "Typ płyty grzewczej",
            "Cechy szczególne", "Zasilanie", "Kolor dominujący", "Kolor", "Sprzedawca", "Współpraca ze SmartHome",
            "Szerokość wnęki", "Szerokość", "Głębokość", "Rozwiązania AI", "Stan produktu");

    private static final List<String> SMARTPHONE_FILTERS = List.of(
            "Promocje i oferty MediaMarkt", "Raty 0%", "Cena", "Marka", "Pamięć RAM", "Pamięć",
            "Przekątna ekranu (cale)", "Oznaczenie modelu", "Cechy szczególne", "System operacyjny",
            "Kolor dominujący", "Złącza", "Zrównoważony rozwój", "Dostępność", "Ocena klienta", "Stan produktu",
            "Sprzedawca");

    private static final List<String> TABLET_FILTERS = List.of(
            "Promocje i oferty MediaMarkt", "Cena", "Marka", "Dostępność", "Ocena klienta", "Matryca",
            "Przekątna ekranu (cale)", "Marka procesora", "Model procesora", "Typ pamięci karty graficznej",
            "Cechy szczególne", "Kolor dominujący", "Pamięć", "Złącza", "Klasa efektywności energetycznej",
            "Zrównoważony rozwój", "Sprzedawca", "Częstotliwość zegara procesora", "Czas pracy na baterii",
            "Rozdzielczość", "Rozdzielczość (w pikselach)", "System operacyjny", "Pamięć RAM", "Format ekranu",
            "Waga", "Rozwiązania AI", "Obszar zastosowania", "Częstotliwość odświeżania (maksymalna)",
            "Funkcje AI", "Stan produktu");

    private static final List<ExtractedAttribute> COFFEE_BRANDS = List.of(
            attr("PHILIPS", 40), attr("DE LONGHI", 14), attr("JURA", 17), attr("SIEMENS", 27), attr("SAECO", 11),
            attr("KRUPS", 23), attr("BEKO", 4), attr("NIVONA", 13), attr("KOENIC – MediaMarkt Poleca", 2),
            attr("WMF", 2), attr("DELONGHI", 39), attr("AMICA", 1), attr("MELITTA", 17), attr("KITCHENAID", 10),
            attr("GAGGIA", 8), attr("SENCOR", 7), attr("CECOTEC", 4), attr("SAGE", 3), attr("DREAME", 3),
            attr("CATLER", 3), attr("TEESA", 2), attr("BOSCH", 2), attr("TCHIBO", 1), attr("TAURUS", 1),
            attr("SPECK", 1), attr("SMEG", 1), attr("PRIXTON", 1), attr("NINJA", 1), attr("MUVIT", 1),
            attr("MIELE", 1), attr("GORENJE", 1), attr("ELDOM", 1), attr("ACOPINO", 1));

    private final MediaMarktParser parser = new MediaMarktParser();

    private static ExtractedAttribute attr(String value, Integer count) {
        return new ExtractedAttribute(value, count);
    }

    private List<ExtractedFilter> parseFixture(String path) {
        return parser.parse(Fixtures.read(path));
    }

    private void assertUnrecognised(String html) {
        assertThatThrownBy(() -> parser.parse(html))
                .isInstanceOfSatisfying(ScrapeException.class,
                        e -> assertThat(e.outcome()).isEqualTo(ScrapeOutcome.UNRECOGNISED_STRUCTURE));
    }

    private void assertUnrecognised(Consumer<MediaMarktState> change) {
        MediaMarktState state = MediaMarktState.coffeeMachines();
        change.accept(state);
        assertUnrecognised(state.toPage());
    }

    private List<ExtractedFilter> parseVariant(Consumer<MediaMarktState> change) {
        MediaMarktState state = MediaMarktState.coffeeMachines();
        change.accept(state);
        return parser.parse(state.toPage());
    }

    @Nested
    @DisplayName("Captured coffee machine page (real evidence)")
    class CoffeeMachines {

        @Test
        void yieldsTwentyFiltersInDisplayOrderWithoutTheCategoryTree() {
            List<ExtractedFilter> filters = parseFixture(COFFEE_PAGE);

            assertThat(names(filters)).containsExactlyElementsOf(COFFEE_FILTERS);
            assertThat(names(filters)).doesNotContain("Kategoria");
        }

        @Test
        void firstFilterIsPromotionsWithItsValuesAndCounts() {
            ExtractedFilter promotions = parseFixture(COFFEE_PAGE).getFirst();

            assertThat(promotions.name()).isEqualTo("Promocje i oferty MediaMarkt");
            assertThat(promotions.type()).isEqualTo(FilterType.LIST);
            assertThat(promotions.attributes()).containsExactly(
                    attr("Cyber Week", 82), attr("MediaMarkt poleca", 14), attr("Nowości", 7));
        }

        @Test
        void secondFilterIsThePriceRangeWithBoundsUnitAndNoAttributes() {
            ExtractedFilter price = parseFixture(COFFEE_PAGE).get(1);

            assertThat(price.name()).isEqualTo("Cena");
            assertThat(price.type()).isEqualTo(FilterType.RANGE);
            assertThat(price.unit()).isEqualTo("zł");
            assertThat(price.minValue()).isEqualByComparingTo("284");
            assertThat(price.maxValue()).isEqualByComparingTo("10899");
            assertThat(price.attributes()).isEmpty();
        }

        @Test
        void thirdFilterIsBrandWithAll33ValuesInSourceOrder() {
            ExtractedFilter brand = parseFixture(COFFEE_PAGE).get(2);

            assertThat(brand.name()).isEqualTo("Marka");
            assertThat(brand.attributes()).hasSize(33).containsExactlyElementsOf(COFFEE_BRANDS);
            assertThat(brand.attributes().subList(0, 3))
                    .containsExactly(attr("PHILIPS", 40), attr("DE LONGHI", 14), attr("JURA", 17));
        }

        @Test
        @DisplayName("near-duplicate brands DE LONGHI and DELONGHI stay two attributes")
        void nearDuplicateBrandsAreNotMerged() {
            ExtractedFilter brand = named(parseFixture(COFFEE_PAGE), "Marka");

            assertThat(values(brand)).contains("DE LONGHI", "DELONGHI");
            assertThat(brand.attributes()).contains(attr("DE LONGHI", 14), attr("DELONGHI", 39));
        }

        @Test
        @DisplayName("the rating interval facet is a list with cumulative counts as delivered")
        void ratingFacetKeepsCumulativeCounts() {
            ExtractedFilter rating = named(parseFixture(COFFEE_PAGE), "Ocena klienta");

            assertThat(rating.type()).isEqualTo(FilterType.LIST);
            assertThat(rating.attributes()).containsExactly(
                    attr("5", 20), attr("4", 160), attr("3", 172), attr("2", 173), attr("1", 174));
        }

        @Test
        @DisplayName("the real state with \\u002F escapes and a bare undefined token parses")
        void jsEscapesAreDecodedAndBareUndefinedIsTolerated() {
            String page = Fixtures.read(COFFEE_PAGE);
            assertThat(page).contains(":undefined}").contains("Sieciowe\\u002Fakumulator");

            ExtractedFilter power = named(parser.parse(page), "Zasilanie");

            assertThat(power.attributes()).containsExactly(
                    attr("Sieciowe", 204), attr("Sieciowe/akumulator", 14), attr("Bateria", 3),
                    attr("Sieciowe/baterie/akumulator", 3));
        }

        @Test
        void everyRangeFilterHasItsUnitAndExactBounds() {
            List<ExtractedFilter> ranges = parseFixture(COFFEE_PAGE).stream()
                    .filter(filter -> filter.type() == FilterType.RANGE)
                    .toList();

            assertThat(ranges).extracting(ExtractedFilter::name, ExtractedFilter::unit).containsExactly(
                    tuple("Cena", "zł"),
                    tuple("Moc maksymalna", "W"),
                    tuple("Liczba kubków", "szt."),
                    tuple("Głębokość", "cm"),
                    tuple("Pojemność zbiornika na wodę", "L"));
            ExtractedFilter cups = named(ranges, "Liczba kubków");
            assertThat(cups.minValue()).isNotNull().isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(cups.maxValue()).isEqualByComparingTo("45");
            ExtractedFilter depth = named(ranges, "Głębokość");
            assertThat(depth.minValue()).isEqualByComparingTo("0.1");
            assertThat(depth.maxValue()).isEqualByComparingTo("57.3");
            assertThat(ranges).allSatisfy(range -> assertThat(range.attributes()).isEmpty());
        }

        @Test
        void listFiltersHaveNoBoundsAndNoUnitInThisCategory() {
            assertThat(parseFixture(COFFEE_PAGE)).filteredOn(filter -> filter.type() == FilterType.LIST)
                    .hasSize(15)
                    .allSatisfy(filter -> {
                        assertThat(filter.minValue()).isNull();
                        assertThat(filter.maxValue()).isNull();
                        assertThat(filter.unit()).isNull();
                        assertThat(filter.attributes()).isNotEmpty();
                    });
        }
    }

    @Nested
    @DisplayName("Output order equals source array order on every captured category")
    class SourceOrder {

        static Stream<Arguments> capturedCategories() {
            return Stream.of(
                    Arguments.of("ekspresy-cisnieniowe-25687.categoryV4.json", COFFEE_FILTERS),
                    Arguments.of("plyty-do-zabudowy-25767.categoryV4.json", HOBS_FILTERS),
                    Arguments.of("smartfony-25983.categoryV4.json", SMARTPHONE_FILTERS),
                    Arguments.of("tablety-multimedialne-26131.categoryV4.json", TABLET_FILTERS));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("capturedCategories")
        void filterNamesFollowTheFacetArray(String file, List<String> expectedNames) {
            List<ExtractedFilter> filters = parser.parse(Fixtures.mediaMarktPageFromJson(file));

            assertThat(names(filters)).containsExactlyElementsOf(expectedNames);
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("capturedCategories")
        void everyFilterAndAttributeMatchesTheCapturedJson(String file, List<String> ignored) {
            List<ExtractedFilter> expected = expectedFromCapturedJson(file);

            List<ExtractedFilter> actual = parser.parse(Fixtures.mediaMarktPageFromJson(file));

            assertThat(actual).hasSameSizeAs(expected);
            for (int i = 0; i < expected.size(); i++) {
                ExtractedFilter want = expected.get(i);
                ExtractedFilter got = actual.get(i);
                assertThat(got.name()).as("filter %d", i + 1).isEqualTo(want.name());
                assertThat(got.type()).as("type of %s", want.name()).isEqualTo(want.type());
                assertThat(got.unit()).as("unit of %s", want.name()).isEqualTo(want.unit());
                assertThat(got.minValue()).as("min of %s", want.name()).isEqualTo(want.minValue());
                assertThat(got.maxValue()).as("max of %s", want.name()).isEqualTo(want.maxValue());
                assertThat(got.attributes()).as("attributes of %s", want.name())
                        .containsExactlyElementsOf(want.attributes());
            }
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {COFFEE_PAGE, HOBS_PAGE})
        void pageFormAndCapturedJsonGiveTheSameFilters(String page) {
            String json = page.replace(".preloaded-state-excerpt.html", ".categoryV4.json").replace("mediamarkt/", "");

            assertThat(parseFixture(page)).isEqualTo(parser.parse(Fixtures.mediaMarktPageFromJson(json)));
        }

        @Test
        @DisplayName("a parent-category tree with child categories is excluded and its entries never leak")
        void categoryTreeWithChildrenIsExcluded() {
            List<ExtractedFilter> filters = parseFixture(HOBS_PAGE);

            assertThat(names(filters)).containsExactlyElementsOf(HOBS_FILTERS);
            MediaMarktState hobs = MediaMarktState.fromFixture("plyty-do-zabudowy-25767.categoryV4.json");
            List<String> treeEntries = new ArrayList<>();
            hobs.facet("Kategoria").get("elements").forEach(element -> treeEntries.add(element.get("name").stringValue()));
            assertThat(treeEntries).hasSize(5);
            assertThat(filters).allSatisfy(filter -> assertThat(values(filter)).doesNotContainAnyElementsOf(treeEntries));
        }

        @Test
        @DisplayName("a list of exactly 200 values is stored as delivered")
        void valueListOfExactly200IsKept() {
            ExtractedFilter models = named(parser.parse(
                    Fixtures.mediaMarktPageFromJson("smartfony-25983.categoryV4.json")), "Oznaczenie modelu");

            assertThat(models.attributes()).hasSize(200);
        }

        @Test
        @DisplayName("float range bounds keep every delivered digit")
        void floatBoundsAreExactDecimals() {
            ExtractedFilter price = named(parser.parse(
                    Fixtures.mediaMarktPageFromJson("smartfony-25983.categoryV4.json")), "Cena");

            assertThat(price.minValue().toPlainString()).isEqualTo("255.16000366210938");
            assertThat(price.maxValue()).isEqualByComparingTo("15999");
        }

        private List<ExtractedFilter> expectedFromCapturedJson(String file) {
            JsonMapper exact = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
            JsonNode rootQuery = exact.readTree(Fixtures.read("mediamarkt/" + file)).get("apolloState").get("ROOT_QUERY");
            JsonNode category = rootQuery.propertyNames().stream()
                    .filter(key -> key.startsWith("categoryV4:"))
                    .map(rootQuery::get)
                    .findFirst()
                    .orElseThrow();
            List<ExtractedFilter> expected = new ArrayList<>();
            for (JsonNode facet : category.get("facets")) {
                String style = facet.get("filterStyle").stringValue();
                String name = facet.get("name").stringValue();
                String unit = facet.get("unit").isNull() ? null : facet.get("unit").stringValue();
                if (style.equals("TREE")) {
                    continue;
                }
                if (style.equals("SLIDER")) {
                    JsonNode element = facet.get("elements").get(0);
                    expected.add(ExtractedFilter.range(name, unit,
                            element.get("absoluteMinValue").decimalValue(), element.get("absoluteMaxValue").decimalValue()));
                    continue;
                }
                List<ExtractedAttribute> attributes = new ArrayList<>();
                for (JsonNode element : facet.get("elements")) {
                    JsonNode count = element.get("totalProducts");
                    attributes.add(attr(element.get("name").stringValue(), count == null || count.isNull() ? null : count.intValue()));
                }
                expected.add(ExtractedFilter.list(name, unit, attributes));
            }
            return expected;
        }
    }

    @Nested
    @DisplayName("Range filters on hand-made variants of the real state")
    class Ranges {

        @Test
        void sliderWithoutElementsIsARangeWithNullBounds() {
            ExtractedFilter price = named(parseVariant(state -> state.facet("Cena").putArray("elements")), "Cena");

            assertThat(price.type()).isEqualTo(FilterType.RANGE);
            assertThat(price.minValue()).isNull();
            assertThat(price.maxValue()).isNull();
            assertThat(price.unit()).isEqualTo("zł");
        }

        @Test
        void sliderWithNullBoundsKeepsThemNull() {
            ExtractedFilter price = named(parseVariant(state -> {
                state.element("Cena", 0).putNull("absoluteMinValue");
                state.element("Cena", 0).remove("absoluteMaxValue");
            }), "Cena");

            assertThat(price.minValue()).isNull();
            assertThat(price.maxValue()).isNull();
        }

        @Test
        void sliderWithMoreThanOneElementIsUnrecognised() {
            assertUnrecognised(state -> state.facet("Cena").withArray("elements")
                    .add(state.element("Cena", 0).deepCopy()));
        }

        @Test
        void sliderBoundThatIsNotANumberIsUnrecognised() {
            assertUnrecognised(state -> state.element("Cena", 0).put("absoluteMinValue", "284"));
        }

        @Test
        void sliderElementThatIsNotAnObjectIsUnrecognised() {
            assertUnrecognised(state -> state.facet("Cena").putArray("elements").add("284-10899"));
        }

        @Test
        void sliderTotalIsNotStoredAsAnAttribute() {
            ExtractedFilter price = named(parseFixture(COFFEE_PAGE), "Cena");

            assertThat(price.attributes()).isEmpty();
        }
    }

    @Nested
    @DisplayName("Counts: null vs 0 and malformed counts")
    class Counts {

        @Test
        void missingOrNullCountIsNullAndZeroIsZero() {
            ExtractedFilter brand = named(parseVariant(state -> {
                state.element("Marka", 0).putNull("totalProducts");
                state.element("Marka", 1).remove("totalProducts");
                state.element("Marka", 2).put("totalProducts", 0);
            }), "Marka");

            assertThat(brand.attributes().subList(0, 4)).containsExactly(
                    attr("PHILIPS", null), attr("DE LONGHI", null), attr("JURA", 0), attr("SIEMENS", 27));
            assertThat(counts(brand)).hasSize(33);
        }

        @ParameterizedTest(name = "totalProducts = {0}")
        @ValueSource(strings = {"\"40\"", "\"1 615\"", "\"1.615\"", "\"(40 Wyniki)\"", "-1", "4.5", "true", "{}", "[]",
                "1e3", "3000000000"})
        void countThatIsNotANonNegativeIntegerIsUnrecognised(String countLiteral) {
            MediaMarktState state = MediaMarktState.coffeeMachines();
            state.element("Marka", 0).put("totalProducts", "__COUNT__");
            String page = state.toPage().replace("\"__COUNT__\"", countLiteral);

            assertUnrecognised(page);
        }
    }

    @Nested
    @DisplayName("Names: trimming, duplicates")
    class NamesAndDuplicates {

        @Test
        void leadingAndTrailingWhitespaceIncludingNbspIsTrimmedButInnerTextIsKept() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.element("Marka", 1).put("name", "\t DE LONGHI\u2007\n");
                state.element("Marka", 8).put("name", "  KOENIC – MediaMarkt  Poleca ");
                state.facet("Marka").put("name", "\u00A0 Marka\u202F");
            });

            ExtractedFilter brand = filters.get(2);
            assertThat(brand.name()).isEqualTo("Marka");
            assertThat(values(brand).subList(0, 3)).containsExactly("PHILIPS", "DE LONGHI", "JURA");
            assertThat(values(brand).get(8)).isEqualTo("KOENIC – MediaMarkt  Poleca");
        }

        @ParameterizedTest(name = "name = [{0}]")
        @ValueSource(strings = {"", " ", "\u00A0", "\u202F\u2007\t\n"})
        void attributeNameThatIsBlankAfterTrimmingIsUnrecognised(String blank) {
            assertUnrecognised(state -> state.element("Marka", 0).put("name", blank));
        }

        @Test
        void facetNameThatIsBlankIsUnrecognised() {
            assertUnrecognised(state -> state.facet("Marka").put("name", "\u00A0"));
        }

        @Test
        void attributeWithoutANameIsUnrecognised() {
            assertUnrecognised(state -> state.element("Marka", 0).putNull("name"));
        }

        @Test
        void duplicateFilterNamesAndDuplicateValueNamesAreKeptWithTheirOwnPositions() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.facet("Dostępność").put("name", "Marka");
                state.element("Marka", 1).put("name", "PHILIPS");
            });

            assertThat(names(filters)).containsSubsequence("Marka", "Marka");
            assertThat(names(filters).stream().filter("Marka"::equals)).hasSize(2);
            assertThat(filters.get(2).attributes().subList(0, 2))
                    .containsExactly(attr("PHILIPS", 40), attr("PHILIPS", 14));
        }

        @Test
        void unitIsKeptForListFacetsAndABlankUnitBecomesNull() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.facet("Marka").put("unit", "szt.");
                state.facet("Cena").put("unit", " \u00A0");
            });

            assertThat(named(filters, "Marka").unit()).isEqualTo("szt.");
            assertThat(named(filters, "Cena").unit()).isNull();
        }

        @Test
        void unitThatIsNotAStringIsUnrecognised() {
            assertUnrecognised(state -> state.facet("Cena").put("unit", 1));
        }
    }

    @Nested
    @DisplayName("Bare undefined tokens are nulls, the word inside strings is kept")
    class UndefinedTokens {

        @Test
        void undefinedInsideStringLiteralsIsPreserved() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.element("Marka", 0).put("name", "undefined");
                state.element("Marka", 1).put("name", "Edycja \"undefined\", undefined}");
            });

            assertThat(values(named(filters, "Marka")).subList(0, 2))
                    .containsExactly("undefined", "Edycja \"undefined\", undefined}");
        }

        @Test
        void bareUndefinedCountIsReadAsAMissingCount() {
            MediaMarktState state = MediaMarktState.coffeeMachines();
            state.element("Marka", 0).put("totalProducts", "__BARE__");
            state.facet("Marka").put("description", "__BARE__");
            String page = state.toPage().replace("\"__BARE__\"", "undefined");
            assertThat(page).contains("\"totalProducts\":undefined");

            ExtractedFilter brand = named(parser.parse(page), "Marka");

            assertThat(brand.attributes().getFirst()).isEqualTo(attr("PHILIPS", null));
        }
    }

    @Nested
    @DisplayName("Unrecognised structure is a failure, never an empty success")
    class UnrecognisedStructure {

        @Test
        void pageWithoutTheStateScriptIsUnrecognised() {
            assertUnrecognised("<html><body><div data-test=\"mms-search-sidenav\">Marka</div>"
                    + "<script>window.dataLayer = [];</script></body></html>");
        }

        @Test
        void emptyBodyIsUnrecognised() {
            assertUnrecognised("");
        }

        @Test
        void pageWithTwoStateScriptsIsUnrecognised() {
            String json = MediaMarktState.coffeeMachines().toJson();
            assertUnrecognised("<html><body><script>window.__PRELOADED_STATE__ = " + json + ";</script>"
                    + "<script>window.__PRELOADED_STATE__ = " + json + ";</script></body></html>");
        }

        @Test
        void assignmentWithoutSpacesAndWithLeadingWhitespaceIsRead() {
            String json = MediaMarktState.coffeeMachines().toJson();

            List<ExtractedFilter> filters = parser.parse("<html><body><script>\n  window.__PRELOADED_STATE__=" + json
                    + "</script></body></html>");

            assertThat(names(filters)).containsExactlyElementsOf(COFFEE_FILTERS);
        }

        @Test
        void stateScriptThatIsNotAnAssignmentIsUnrecognised() {
            assertUnrecognised("<html><body><script>window.__PRELOADED_STATE__ && boot();</script></body></html>");
        }

        @Test
        void corruptedJsonIsUnrecognised() {
            String json = MediaMarktState.coffeeMachines().toJson();
            assertUnrecognised(Fixtures.preloadedStatePage(json.substring(0, json.length() / 2)));
        }

        @Test
        void trailingCodeAfterTheStateObjectIsUnrecognised() {
            String json = MediaMarktState.coffeeMachines().toJson();
            assertUnrecognised(Fixtures.preloadedStatePage(json + "; window.__BUILD__ = 1"));
        }

        @Test
        void stateThatIsNotAnObjectIsUnrecognised() {
            assertUnrecognised(Fixtures.preloadedStatePage("[]"));
        }

        @Test
        void stateWithoutApolloStateIsUnrecognised() {
            assertUnrecognised(state -> state.root().remove("apolloState"));
        }

        @Test
        void stateWithoutCategoryEntryIsUnrecognised() {
            assertUnrecognised(state -> state.rootQuery().remove(state.categoryKey()));
        }

        @Test
        @DisplayName("two categoryV4 entries are ambiguous")
        void twoCategoryEntriesAreUnrecognised() {
            assertUnrecognised(state -> state.rootQuery().set(
                    state.categoryKey().replace("}", ",\"sort\":\"currentprice+asc\"}"), state.category().deepCopy()));
        }

        @Test
        void categoryEntryThatIsNotAnObjectIsUnrecognised() {
            assertUnrecognised(state -> state.rootQuery().putNull(state.categoryKey()));
        }

        @Test
        void missingMetaIsUnrecognised() {
            assertUnrecognised(state -> state.category().putNull("meta"));
        }

        @ParameterizedTest(name = "categoryName = [{0}]")
        @ValueSource(strings = {"", "   "})
        void blankCategoryNameIsUnrecognised(String blank) {
            assertUnrecognised(state -> ((ObjectNode) state.category().get("meta")).put("categoryName", blank));
        }

        @Test
        void missingFacetsIsUnrecognised() {
            assertUnrecognised(state -> state.category().remove("facets"));
        }

        @Test
        void facetsThatAreNotAnArrayIsUnrecognised() {
            assertUnrecognised(state -> state.category().putObject("facets"));
        }

        @Test
        void facetThatIsNotAnObjectIsUnrecognised() {
            assertUnrecognised(state -> state.facets().add("Marka"));
        }

        @Test
        void unknownFilterStyleIsUnrecognisedAndNamed() {
            MediaMarktState state = MediaMarktState.coffeeMachines();
            state.facet("Kolor").put("filterStyle", "COLOR_SWATCH");

            assertThatThrownBy(() -> parser.parse(state.toPage()))
                    .isInstanceOfSatisfying(ScrapeException.class, e -> {
                        assertThat(e.outcome()).isEqualTo(ScrapeOutcome.UNRECOGNISED_STRUCTURE);
                        assertThat(e.getMessage()).contains("COLOR_SWATCH");
                    });
        }

        @Test
        void missingFilterStyleIsUnrecognised() {
            assertUnrecognised(state -> state.facet("Kolor").remove("filterStyle"));
        }

        @Test
        void listFacetWithoutElementsArrayIsUnrecognised() {
            assertUnrecognised(state -> state.facet("Marka").remove("elements"));
        }

        @Test
        void elementThatIsNotAnObjectIsUnrecognised() {
            assertUnrecognised(state -> state.facet("Marka").withArray("elements").add("BOSCH"));
        }

        @Test
        @DisplayName("the captured 404 page (facets [] but meta null) is not an empty listing")
        void capturedNotFoundPageIsUnrecognised() {
            assertUnrecognised(Fixtures.read(NOT_FOUND_PAGE));
        }
    }

    @Nested
    @DisplayName("Legitimately empty listings")
    class EmptyListing {

        @Test
        void emptyFacetArrayOnARecognisedListingIsAnEmptySuccess() {
            assertThat(parseVariant(state -> state.category().putArray("facets"))).isEmpty();
        }

        @Test
        void listingWithOnlyTheCategoryTreeIsAnEmptySuccess() {
            assertThat(parseVariant(state -> state.keepOnlyFacets("Kategoria"))).isEmpty();
        }

        @Test
        void listFacetWithNoElementsIsKeptWithoutAttributes() {
            ExtractedFilter brand = named(parseVariant(state -> state.facet("Marka").putArray("elements")), "Marka");

            assertThat(brand.type()).isEqualTo(FilterType.LIST);
            assertThat(brand.attributes()).isEmpty();
        }
    }

    @Test
    @DisplayName("a 2.5 MB page parses in under 2 s")
    void largePageParsesQuickly() {
        MediaMarktState state = MediaMarktState.coffeeMachines();
        char[] padding = new char[1_700_000];
        Arrays.fill(padding, 'x');
        state.root().putObject("reduxInitialStore").put("padding", new String(padding));
        String page = state.toPage().replace("<body>", "<body><div>" + "<p>produkt</p>".repeat(60_000) + "</div>");
        assertThat(page.length()).isGreaterThan(2_500_000);
        parser.parse(Fixtures.read(COFFEE_PAGE));

        List<ExtractedFilter> filters = assertTimeout(Duration.ofSeconds(2), () -> parser.parse(page));

        assertThat(names(filters)).containsExactlyElementsOf(COFFEE_FILTERS);
    }
}
