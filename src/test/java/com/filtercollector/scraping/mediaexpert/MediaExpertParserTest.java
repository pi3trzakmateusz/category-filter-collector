package com.filtercollector.scraping.mediaexpert;

import static com.filtercollector.support.Filters.counts;
import static com.filtercollector.support.Filters.named;
import static com.filtercollector.support.Filters.names;
import static com.filtercollector.support.Filters.values;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.FilterType;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.support.Fixtures;
import com.filtercollector.support.MediaExpertState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class MediaExpertParserTest {

    private static final String HOBS_STATE = "mediaexpert/plyty-do-zabudowy.filter-state.json";
    private static final String SSR_FRAGMENT = "mediaexpert/plyty-do-zabudowy.ssr-filters-fragment.html";

    private static final List<String> HOBS_FILTERS = List.of(
            "DOSTĘPNOŚĆ", "PROMOCJE", "TOP HIT", "RATY", "MARKA", "RODZAJ PŁYTY", "KOLOR DOMINUJĄCY",
            "SZEROKOŚĆ [cm]", "LICZBA PÓL GRZEWCZYCH", "NAPIĘCIE ZASILANIA [V]", "ŁĄCZENIE PÓL GRZEJNYCH",
            "Z OKAPEM", "WYKONANIE PŁYTY GRZEWCZEJ", "STEROWANIE PŁYTY GRZEWCZEJ", "POŁĄCZENIE Z OKAPEM",
            "RUSZT PŁYTY GRZEWCZEJ", "MOŻLIWOŚĆ MONTAŻU NA RÓWNI Z BLATEM", "WSKAŹNIK CIEPŁA RESZTKOWEGO",
            "PALNIK WOK", "OCENA UŻYTKOWNIKÓW");

    private static final List<ExtractedAttribute> HOBS_BRANDS = List.of(
            attr("ELECTROLUX", 80), attr("BOSCH", 49), attr("SAMSUNG", 28), attr("HISENSE", 13), attr("AMICA", 60),
            attr("WHIRLPOOL", 40), attr("SIEMENS", 24), attr("BEKO", 33), attr("HAIER", 29), attr("AEG", 11),
            attr("TEKA", 38), attr("GORENJE", 23), attr("SOLGAZ", 20), attr("SMEG", 39), attr("MIELE", 8),
            attr("CANDY", 24), attr("CONCEPT", 4), attr("INDESIT", 1), attr("AKPO", 8), attr("SHARP", 1),
            attr("MIDEA", 9), attr("MPM", 17), attr("LIN", 9), attr("DYNAXO", 9), attr("FINLUX", 3),
            attr("BERG", 7), attr("TCL", 1), attr("FALMEC", 4), attr("ETA", 3), attr("SMITH&BROWN", 5),
            attr("PHILCO", 2), attr("VDB", 2), attr("ELICA", 13), attr("ISEASY", 28), attr("LG", 1),
            attr("GASMASTER", 1), attr("ELECTRO-LINE", 1), attr("GRUNDIG", 4), attr("XBERG", 8), attr("BRANDT", 3),
            attr("KLUGE", 2), attr("ASKO", 9), attr("DREAME", 2), attr("FRANKE", 31));

    private final MediaExpertParser parser = new MediaExpertParser();

    private static ExtractedAttribute attr(String value, Integer count) {
        return new ExtractedAttribute(value, count);
    }

    private List<ExtractedFilter> parseHobs() {
        return parser.parseState(Fixtures.read(HOBS_STATE));
    }

    private List<ExtractedFilter> parseVariant(Consumer<MediaExpertState> change) {
        MediaExpertState state = MediaExpertState.hobs();
        change.accept(state);
        return parser.parseState(state.toJson());
    }

    private void assertStateUnrecognised(String json) {
        assertThatThrownBy(() -> parser.parseState(json))
                .isInstanceOfSatisfying(ScrapeException.class,
                        e -> assertThat(e.outcome()).isEqualTo(ScrapeOutcome.UNRECOGNISED_STRUCTURE));
    }

    private void assertStateUnrecognised(Consumer<MediaExpertState> change) {
        MediaExpertState state = MediaExpertState.hobs();
        change.accept(state);
        assertStateUnrecognised(state.toJson());
    }

    private void assertPageFails(String html, ScrapeOutcome outcome) {
        assertThatThrownBy(() -> parser.stateId(html))
                .isInstanceOfSatisfying(ScrapeException.class, e -> assertThat(e.outcome()).isEqualTo(outcome));
    }

    private static String listingPage(String stateScripts) {
        return "<!DOCTYPE html><html lang=\"pl\"><head><title>Płyty do zabudowy</title></head><body>"
                + "<div class=\"layout-listing\">" + Fixtures.read(SSR_FRAGMENT) + "</div>"
                + stateScripts + "</body></html>";
    }

    @Nested
    @DisplayName("Captured state of 'Płyty do zabudowy' (real evidence)")
    class CapturedHobs {

        @Test
        void yieldsTwentyFiltersInStateOrderWithoutAPriceFilter() {
            List<ExtractedFilter> filters = parseHobs();

            assertThat(names(filters)).containsExactlyElementsOf(HOBS_FILTERS);
            assertThat(names(filters)).doesNotContain("CENA");
            assertThat(filters).allSatisfy(filter -> {
                assertThat(filter.type()).isEqualTo(FilterType.LIST);
                assertThat(filter.unit()).isNull();
                assertThat(filter.minValue()).isNull();
                assertThat(filter.maxValue()).isNull();
            });
        }

        @Test
        void firstFilterIsAvailability() {
            ExtractedFilter availability = parseHobs().getFirst();

            assertThat(availability.name()).isEqualTo("DOSTĘPNOŚĆ");
            assertThat(availability.attributes()).containsExactly(attr("Dostępny natychmiast", 455));
        }

        @Test
        @DisplayName("brand at position 5 has all 44 values although the server HTML shows only 5")
        void brandHasAll44ValuesInSourceOrder() {
            ExtractedFilter brand = parseHobs().get(4);

            assertThat(brand.name()).isEqualTo("MARKA");
            assertThat(brand.attributes()).hasSize(44).containsExactlyElementsOf(HOBS_BRANDS);
            assertThat(Fixtures.read(SSR_FRAGMENT)).contains("Pokaż więcej").doesNotContain("WHIRLPOOL");
        }

        @Test
        @DisplayName("last filter is the user rating with cumulative counts as delivered")
        void lastFilterIsUserRating() {
            ExtractedFilter rating = parseHobs().getLast();

            assertThat(rating.name()).isEqualTo("OCENA UŻYTKOWNIKÓW");
            assertThat(rating.attributes()).containsExactly(
                    attr("5", 120), attr("od 4", 479), attr("od 3", 505), attr("od 2", 514), attr("od 1", 517));
        }

        @Test
        @DisplayName("grouped widths give the 7 top-level groups and none of the nested values")
        void groupedValuesAreTopLevelOnly() {
            ExtractedFilter width = named(parseHobs(), "SZEROKOŚĆ [cm]");

            assertThat(width.attributes()).containsExactly(
                    attr("do 50", 90), attr("od 50.1 do 55", 3), attr("od 55.1 do 60", 421),
                    attr("od 60.1 do 65", 24), attr("od 65.1 do 70", 14), attr("od 70.1 do 75", 28),
                    attr("od 75.1", 127));
            assertThat(values(width)).doesNotContain("28.4", "28.8", "29");
        }

        @Test
        @DisplayName("' Stal nierdzewna' is returned as 'Stal nierdzewna'")
        void leadingSpaceIsTrimmed() {
            ExtractedFilter finish = named(parseHobs(), "WYKONANIE PŁYTY GRZEWCZEJ");

            assertThat(finish.attributes().getFirst()).isEqualTo(attr("Stal nierdzewna", 79));
            assertThat(values(finish)).hasSize(12).noneMatch(value -> value.startsWith(" "));
        }

        @Test
        @DisplayName("Polish names are exact and repeated Tak/Nie values stay per filter")
        void diacriticsAndRepeatedValuesAreKept() {
            List<ExtractedFilter> filters = parseHobs();

            assertThat(named(filters, "ŁĄCZENIE PÓL GRZEJNYCH").attributes())
                    .containsExactly(attr("Tak", 257), attr("Nie", 133));
            assertThat(named(filters, "Z OKAPEM").attributes()).containsExactly(attr("Tak", 42), attr("Nie", 402));
            assertThat(values(named(filters, "RUSZT PŁYTY GRZEWCZEJ"))).containsExactly(
                    "Emaliowany", "Żeliwny", "Dwuczęściowy", "Trzyczęściowy", "Czteroczęściowy", "Pięcioczęściowy",
                    "Pojedynczy", "Brak");
        }

        @Test
        @DisplayName("every filter's values equal the state's top-level values in array order")
        void everyAttributeListMatchesTheCapturedState() {
            JsonNode filtersNode = MediaExpertState.hobs().filters();
            List<ExtractedFilter> filters = parseHobs();

            assertThat(filters).hasSize(filtersNode.size());
            for (int i = 0; i < filters.size(); i++) {
                JsonNode source = filtersNode.get(i);
                List<ExtractedAttribute> expected = new ArrayList<>();
                for (JsonNode value : source.get("filter_value")) {
                    expected.add(attr(value.get("name").stringValue().strip(), value.get("product_count").intValue()));
                }
                assertThat(filters.get(i).name()).isEqualTo(source.get("name").stringValue());
                assertThat(filters.get(i).attributes()).as(source.get("name").stringValue())
                        .containsExactlyElementsOf(expected);
            }
        }
    }

    @Nested
    @DisplayName("Assignment example (synthetic fixture with the assignment's values)")
    class AssignmentExample {

        @Test
        @DisplayName("Status then Producent, hidden filter between them excluded")
        void version1GivesStatusAndProducerInOrder() {
            List<ExtractedFilter> filters =
                    parser.parseState(Fixtures.read("mediaexpert/plyty-grzewcze-state-v1.synthetic.json"));

            assertThat(names(filters)).containsExactly("Status", "Producent");
            assertThat(filters.get(0).attributes()).containsExactly(
                    attr("Nowość", 22), attr("Dostępny", 269), attr("Niedostępny", 10), attr("Wysyłka w 24h", 262));
            assertThat(filters.get(1).attributes()).containsExactly(
                    attr("Amica", 43), attr("Amzchef", 1), attr("Beko", 33), attr("Bosch", 35), attr("Candy", 2),
                    attr("Ciarko Design", 5));
        }

        @Test
        @DisplayName("version 2 keeps a null count distinct from an explicit 0")
        void version2HasNullAndZeroCounts() {
            List<ExtractedFilter> filters =
                    parser.parseState(Fixtures.read("mediaexpert/plyty-grzewcze-state-v2.synthetic.json"));

            assertThat(filters.get(0).attributes()).containsExactly(
                    attr("Nowość", 22), attr("Dostępny", 271), attr("Niedostępny", 10), attr("Wysyłka w 24h", null));
            assertThat(filters.get(1).attributes()).endsWith(attr("Bosch", 36), attr("Candy", 2),
                    attr("Ciarko Design", 5), attr("Electrolux", 0));
        }
    }

    @Nested
    @DisplayName("Hidden filters excluded, optional filters appended (hand-made variants of the real state)")
    class HiddenAndOptional {

        @Test
        void hiddenFiltersAreDroppedAndOptionalOnesFollowTheOthersInStateOrder() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.filter("PROMOCJE").put("hidden", true);
                state.filter("TOP HIT").put("optional", true);
                state.filter("SZEROKOŚĆ [cm]").put("optional", true);
                state.filter("PALNIK WOK").put("hidden", true).put("optional", true);
            });

            assertThat(names(filters)).containsExactly(
                    "DOSTĘPNOŚĆ", "RATY", "MARKA", "RODZAJ PŁYTY", "KOLOR DOMINUJĄCY", "LICZBA PÓL GRZEWCZYCH",
                    "NAPIĘCIE ZASILANIA [V]", "ŁĄCZENIE PÓL GRZEJNYCH", "Z OKAPEM", "WYKONANIE PŁYTY GRZEWCZEJ",
                    "STEROWANIE PŁYTY GRZEWCZEJ", "POŁĄCZENIE Z OKAPEM", "RUSZT PŁYTY GRZEWCZEJ",
                    "MOŻLIWOŚĆ MONTAŻU NA RÓWNI Z BLATEM", "WSKAŹNIK CIEPŁA RESZTKOWEGO", "OCENA UŻYTKOWNIKÓW",
                    "TOP HIT", "SZEROKOŚĆ [cm]");
        }

        @Test
        void optionalOrderIsStateOrderEvenWhenTheOrderFieldSaysOtherwise() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.filter("OCENA UŻYTKOWNIKÓW").put("optional", true).put("order", 1);
                state.filter("DOSTĘPNOŚĆ").put("optional", true).put("order", 99);
            });

            assertThat(names(filters).subList(18, 20)).containsExactly("DOSTĘPNOŚĆ", "OCENA UŻYTKOWNIKÓW");
            assertThat(names(filters).getFirst()).isEqualTo("PROMOCJE");
        }

        @Test
        void missingFlagsDefaultToVisibleRequiredAndCounted() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.filter("MARKA").remove("hidden");
                state.filter("MARKA").remove("optional");
                state.filter("MARKA").remove("show_product_count");
            });

            assertThat(filters.get(4).name()).isEqualTo("MARKA");
            assertThat(filters.get(4).attributes()).containsExactlyElementsOf(HOBS_BRANDS);
        }

        @Test
        void nullFlagsDefaultLikeMissingOnes() {
            List<ExtractedFilter> filters = parseVariant(state -> state.filter("MARKA")
                    .putNull("hidden").putNull("optional").putNull("show_product_count"));

            assertThat(names(filters)).containsExactlyElementsOf(HOBS_FILTERS);
            assertThat(counts(filters.get(4))).doesNotContainNull();
        }

        @Test
        void flagThatIsNotABooleanIsUnrecognised() {
            assertStateUnrecognised(state -> state.filter("MARKA").put("hidden", "true"));
        }

        @Test
        void hiddenFilterIsDroppedEvenWhenItsContentIsMalformed() {
            List<ExtractedFilter> filters = parseVariant(state -> state.filter("PROMOCJE")
                    .put("hidden", true).put("name", " ").remove("filter_value"));

            assertThat(names(filters)).hasSize(19).doesNotContain("PROMOCJE");
        }
    }

    @Nested
    @DisplayName("Counts")
    class Counts {

        @Test
        void missingOrNullCountIsNullAndZeroIsZero() {
            ExtractedFilter brand = named(parseVariant(state -> {
                state.value("MARKA", 0).putNull("product_count");
                state.value("MARKA", 1).remove("product_count");
                state.value("MARKA", 2).put("product_count", 0);
            }), "MARKA");

            assertThat(brand.attributes().subList(0, 4)).containsExactly(
                    attr("ELECTROLUX", null), attr("BOSCH", null), attr("SAMSUNG", 0), attr("HISENSE", 13));
        }

        @Test
        void filterThatHidesItsCountsHasNullCountsEvenWhenTheStateHasThem() {
            ExtractedFilter brand = named(parseVariant(state -> state.filter("MARKA").put("show_product_count", false)),
                    "MARKA");

            assertThat(values(brand)).containsExactlyElementsOf(HOBS_BRANDS.stream().map(ExtractedAttribute::value).toList());
            assertThat(counts(brand)).hasSize(44).containsOnlyNulls();
        }

        @ParameterizedTest(name = "product_count = {0}")
        @ValueSource(strings = {"\"80\"", "\"1 615\"", "\"(80)\"", "-1", "80.5", "false", "{}", "1e2", "3000000000"})
        void countThatIsNotANonNegativeIntegerIsUnrecognised(String literal) {
            MediaExpertState state = MediaExpertState.hobs();
            state.value("MARKA", 0).put("product_count", "__COUNT__");

            assertStateUnrecognised(state.toJson().replace("\"__COUNT__\"", literal));
        }
    }

    @Nested
    @DisplayName("Names")
    class NamesAndDuplicates {

        @Test
        void nbspAndOtherSpaceSeparatorsAreTrimmed() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.value("MARKA", 0).put("name", "\u2007ELECTROLUX\u00A0");
                state.value("MARKA", 29).put("name", " SMITH & BROWN ");
                state.filter("MARKA").put("name", "\u00A0MARKA\u202F ");
            });

            ExtractedFilter brand = filters.get(4);
            assertThat(brand.name()).isEqualTo("MARKA");
            assertThat(values(brand).getFirst()).isEqualTo("ELECTROLUX");
            assertThat(values(brand).get(29)).isEqualTo("SMITH & BROWN");
        }

        @ParameterizedTest(name = "name = [{0}]")
        @ValueSource(strings = {"", " ", "\u00A0", "\n\t\u202F"})
        @DisplayName("a value whose name is empty after trimming is unrecognised")
        void blankValueNameIsUnrecognised(String blank) {
            assertStateUnrecognised(state -> state.value("MARKA", 3).put("name", blank));
        }

        @Test
        void blankFilterNameIsUnrecognised() {
            assertStateUnrecognised(state -> state.filter("MARKA").put("name", "  "));
        }

        @Test
        void missingValueNameIsUnrecognised() {
            assertStateUnrecognised(state -> state.value("MARKA", 3).remove("name"));
        }

        @Test
        void numericValueNameIsUnrecognised() {
            assertStateUnrecognised(state -> state.value("OCENA UŻYTKOWNIKÓW", 0).put("name", 5));
        }

        @Test
        void duplicateFilterAndValueNamesAreKept() {
            List<ExtractedFilter> filters = parseVariant(state -> {
                state.filter("TOP HIT").put("name", "PROMOCJE");
                state.value("MARKA", 1).put("name", "ELECTROLUX");
            });

            assertThat(names(filters).subList(1, 3)).containsExactly("PROMOCJE", "PROMOCJE");
            assertThat(filters.get(4).attributes().subList(0, 2))
                    .containsExactly(attr("ELECTROLUX", 80), attr("ELECTROLUX", 49));
        }
    }

    @Nested
    @DisplayName("Unrecognised state documents are failures, never empty successes")
    class UnrecognisedState {

        @Test
        void invalidJsonIsUnrecognised() {
            String json = Fixtures.read(HOBS_STATE);
            assertStateUnrecognised(json.substring(0, json.length() / 3));
        }

        @Test
        void emptyDocumentIsUnrecognised() {
            assertStateUnrecognised("");
        }

        @Test
        void htmlInsteadOfJsonIsUnrecognised() {
            assertStateUnrecognised(Fixtures.read("mediaexpert/curl-403-challenge-trimmed.html"));
        }

        @Test
        void trailingContentAfterTheDocumentIsUnrecognised() {
            assertStateUnrecognised(Fixtures.read(HOBS_STATE) + " {}");
        }

        @Test
        void rootThatIsNotAnObjectIsUnrecognised() {
            assertStateUnrecognised("[{\"Product:NewFilterServiceState.state\":{\"filters\":[]}}]");
        }

        @Test
        void documentWithoutTheFilterStateKeyIsUnrecognised() {
            assertStateUnrecognised(state -> state.root().set("Product:FilterServiceState.state",
                    state.root().remove(MediaExpertState.FILTER_STATE_KEY)));
        }

        @Test
        void filterStateThatIsNotAnObjectIsUnrecognised() {
            assertStateUnrecognised("{\"Product:NewFilterServiceState.state\":[]}");
        }

        @Test
        void missingFiltersArrayIsUnrecognised() {
            assertStateUnrecognised(state -> state.state().remove("filters"));
        }

        @Test
        void filtersThatAreNotAnArrayIsUnrecognised() {
            assertStateUnrecognised(state -> state.state().putObject("filters"));
        }

        @Test
        void filterThatIsNotAnObjectIsUnrecognised() {
            assertStateUnrecognised(state -> state.filters().add("MARKA"));
        }

        @Test
        void filterWithoutValuesArrayIsUnrecognised() {
            assertStateUnrecognised(state -> state.filter("MARKA").remove("filter_value"));
        }

        @Test
        void valueThatIsNotAnObjectIsUnrecognised() {
            assertStateUnrecognised(state -> state.filter("MARKA").withArray("filter_value").add("BOSCH"));
        }
    }

    @Nested
    @DisplayName("Legitimately empty state")
    class EmptyState {

        @Test
        void emptyFiltersArrayIsAnEmptySuccess() {
            assertThat(parseVariant(state -> state.state().putArray("filters"))).isEmpty();
        }

        @Test
        void stateWhoseFiltersAreAllHiddenIsAnEmptySuccess() {
            assertThat(parseVariant(state -> state.filters()
                    .forEach(filter -> ((ObjectNode) filter).put("hidden", true)))).isEmpty();
        }

        @Test
        void filterWithNoValuesIsKeptWithoutAttributes() {
            ExtractedFilter top = named(parseVariant(state -> state.filter("TOP HIT").putArray("filter_value")), "TOP HIT");

            assertThat(top.attributes()).isEmpty();
        }
    }

    @Nested
    @DisplayName("State id from the listing page")
    class StateId {

        @Test
        void stateIdIsReadFromTheSsrStateScriptNextToTheRealFiltersBox() {
            String page = listingPage("<script type=\"ssr-state\" id=\"state\">849d2a5f1-0b6e_4c1d</script>");

            assertThat(parser.stateId(page)).isEqualTo("849d2a5f1-0b6e_4c1d");
        }

        @Test
        void surroundingWhitespaceOfTheIdIsIgnored() {
            String page = listingPage("<script type=\"ssr-state\" id=\"state\">\n  849d2a5f1  \n</script>");

            assertThat(parser.stateId(page)).isEqualTo("849d2a5f1");
        }

        @Test
        void maximumLengthIdIsAccepted() {
            String id = "a".repeat(128);

            assertThat(parser.stateId(listingPage("<script type=\"ssr-state\" id=\"state\">" + id + "</script>")))
                    .isEqualTo(id);
        }

        @Test
        @DisplayName("a category hub page without #filtersBox is not a listing")
        void hubPageWithoutFiltersBoxIsNotAListingPage() {
            String hub = "<!DOCTYPE html><html><body><div class=\"layout-category\"><h1>AGD do zabudowy</h1>"
                    + "<a href=\"/agd-do-zabudowy/plyty-do-zabudowy\">Płyty do zabudowy</a></div>"
                    + "<script type=\"ssr-state\" id=\"state\">849d2a5f1</script></body></html>";

            assertPageFails(hub, ScrapeOutcome.NOT_A_LISTING_PAGE);
        }

        @Test
        void challengePageIsNotAListingPage() {
            assertPageFails(Fixtures.read("mediaexpert/curl-403-challenge-trimmed.html"), ScrapeOutcome.NOT_A_LISTING_PAGE);
        }

        @Test
        void listingWithoutStateScriptIsUnrecognised() {
            assertPageFails(listingPage(""), ScrapeOutcome.UNRECOGNISED_STRUCTURE);
        }

        @Test
        void listingWithTwoStateScriptsIsUnrecognised() {
            assertPageFails(listingPage("<script type=\"ssr-state\" id=\"state\">a1</script>"
                    + "<script type=\"ssr-state\" id=\"state\">b2</script>"), ScrapeOutcome.UNRECOGNISED_STRUCTURE);
        }

        @Test
        void stateScriptWithAnotherTypeIsNotUsed() {
            assertPageFails(listingPage("<script type=\"application/json\" id=\"state\">a1</script>"),
                    ScrapeOutcome.UNRECOGNISED_STRUCTURE);
        }

        @ParameterizedTest(name = "id = [{0}]")
        @ValueSource(strings = {"", "../x", "a/b", "abc?x=1", "id with space", "%2e%2e", "{\"filters\":[]}"})
        void idThatIsNotAPlainTokenIsUnrecognised(String id) {
            assertPageFails(listingPage("<script type=\"ssr-state\" id=\"state\">" + id + "</script>"),
                    ScrapeOutcome.UNRECOGNISED_STRUCTURE);
        }

        @Test
        void idLongerThan128CharactersIsUnrecognised() {
            assertPageFails(listingPage("<script type=\"ssr-state\" id=\"state\">" + "a".repeat(129) + "</script>"),
                    ScrapeOutcome.UNRECOGNISED_STRUCTURE);
        }
    }
}
