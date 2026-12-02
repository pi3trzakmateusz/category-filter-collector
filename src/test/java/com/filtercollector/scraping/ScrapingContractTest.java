package com.filtercollector.scraping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ScrapingContractTest {

    @Nested
    @DisplayName("Name trimming")
    class NameTrimming {

        @ParameterizedTest(name = "[{0}]")
        @ValueSource(strings = {" Stal nierdzewna", "Stal nierdzewna ", "\u00A0Stal nierdzewna\u00A0",
                "\u2007Stal nierdzewna\u202F", "\t\nStal nierdzewna\r\n", "\u3000Stal nierdzewna"})
        void leadingAndTrailingWhitespaceAndSpaceSeparatorsAreRemoved(String raw) {
            assertThat(Names.trim(raw)).isEqualTo("Stal nierdzewna");
        }

        @ParameterizedTest(name = "[{0}]")
        @ValueSource(strings = {"DE LONGHI", "Stal  nierdzewna", "KOENIC – MediaMarkt Poleca", "ŁĄCZENIE PÓL GRZEJNYCH",
                "a\u00A0b", "2x eSIM"})
        void innerTextCaseAndDiacriticsAreUntouched(String name) {
            assertThat(Names.trim(name)).isEqualTo(name);
        }

        @Test
        void nameOutsideTheBasicPlaneIsKept() {
            assertThat(Names.trim(" \uD83D\uDD25 Hit ")).isEqualTo("\uD83D\uDD25 Hit");
        }

        @ParameterizedTest(name = "[{0}]")
        @ValueSource(strings = {"", " ", "\u00A0\u2007\u202F", "\t\n"})
        void blankNameIsAnUnrecognisedStructure(String blank) {
            assertThatThrownBy(() -> Names.requireNonBlank(blank, "Name of filter 3"))
                    .isInstanceOfSatisfying(ScrapeException.class,
                            e -> assertThat(e.outcome()).isEqualTo(ScrapeOutcome.UNRECOGNISED_STRUCTURE));
        }
    }

    @Nested
    @DisplayName("Extracted filter invariants")
    class ExtractedValues {

        @Test
        void rangeFilterHasNoAttributesAndListFilterHasNoBounds() {
            ExtractedFilter range = ExtractedFilter.range("Cena", "zł", new BigDecimal("284"), new BigDecimal("10899"));

            assertThat(range.type()).isEqualTo(FilterType.RANGE);
            assertThat(range.attributes()).isEmpty();
            assertThatThrownBy(() -> new ExtractedFilter("Cena", FilterType.RANGE, null, null, null,
                    List.of(new ExtractedAttribute("284-10899", 1)))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ExtractedFilter("Marka", FilterType.LIST, null, BigDecimal.ONE, null, List.of()))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void filterNeedsANameAndAType() {
            assertThatThrownBy(() -> ExtractedFilter.list(" ", null, List.of())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ExtractedFilter("Marka", null, null, null, null, List.of()))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void attributesAreCopiedSoLaterChangesDoNotLeakIn() {
            List<ExtractedAttribute> source = new ArrayList<>(List.of(new ExtractedAttribute("PHILIPS", 40)));
            ExtractedFilter brand = ExtractedFilter.list("Marka", null, source);

            source.add(new ExtractedAttribute("JURA", 17));

            assertThat(brand.attributes()).containsExactly(new ExtractedAttribute("PHILIPS", 40));
        }

        @Test
        void attributeCountMayBeNullOrZeroButNotNegative() {
            assertThat(new ExtractedAttribute("Wysyłka w 24h", null).productCount()).isNull();
            assertThat(new ExtractedAttribute("Electrolux", 0).productCount()).isZero();
            assertThatThrownBy(() -> new ExtractedAttribute("Electrolux", -1)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ExtractedAttribute(" ", 1)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void scrapeFailureCannotCarrySuccess() {
            assertThatThrownBy(() -> new ScrapeException(ScrapeOutcome.SUCCESS, "no"))
                    .isInstanceOf(IllegalArgumentException.class);
            ScrapeException blocked = new ScrapeException(ScrapeOutcome.BLOCKED, "challenge", 403, null);
            assertThat(blocked.outcome()).isEqualTo(ScrapeOutcome.BLOCKED);
            assertThat(blocked.httpStatus()).isEqualTo(403);
        }
    }

    @Nested
    @DisplayName("Adapters are selected by retailer id")
    class AdapterRegistry {

        private RetailerAdapter adapter(String id) {
            return new RetailerAdapter() {
                @Override
                public String retailerId() {
                    return id;
                }

                @Override
                public ScrapedCategory scrape(URI categoryUrl) {
                    return new ScrapedCategory(categoryUrl, List.of());
                }
            };
        }

        @Test
        void adaptersAreFoundByTheirId() {
            RetailerAdapter mediamarkt = adapter("mediamarkt");
            RetailerAdapter mediaexpert = adapter("mediaexpert");
            RetailerAdapters adapters = new RetailerAdapters(List.of(mediamarkt, mediaexpert));

            assertThat(adapters.get("mediaexpert")).isSameAs(mediaexpert);
            assertThat(adapters.supports("mediamarkt")).isTrue();
            assertThat(adapters.supports("euro")).isFalse();
            assertThat(adapters.retailerIds()).containsExactly("mediamarkt", "mediaexpert");
        }

        @Test
        void twoAdaptersWithTheSameIdAreAStartupError() {
            assertThatThrownBy(() -> new RetailerAdapters(List.of(adapter("mediamarkt"), adapter("mediamarkt"))))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("mediamarkt");
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource({"euro", "MEDIAMARKT"})
        void unknownIdIsAnError(String id) {
            RetailerAdapters adapters = new RetailerAdapters(List.of(adapter("mediamarkt")));

            assertThatThrownBy(() -> adapters.get(id)).isInstanceOf(IllegalStateException.class);
        }
    }
}
