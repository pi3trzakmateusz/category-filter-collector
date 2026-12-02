package com.filtercollector.scraping;

import static com.filtercollector.support.Filters.named;
import static com.filtercollector.support.Filters.names;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import com.filtercollector.scraping.http.HostThrottle;
import com.filtercollector.scraping.http.HttpFetcher;
import com.filtercollector.scraping.http.OutboundPolicy;
import com.filtercollector.scraping.mediaexpert.MediaExpertAdapter;
import com.filtercollector.scraping.mediamarkt.MediaMarktAdapter;
import com.filtercollector.support.Fixtures;
import com.filtercollector.support.Loopback;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class AdapterFlowTest {

    private static final String STATE_ID = "849d2a5f1-test";

    @RegisterExtension
    static WireMockExtension site = WireMockExtension.newInstance().options(Loopback.wireMock()).build();

    private final HttpFetcher fetcher = new HttpFetcher(
            new HttpFetcher.Settings("category-filter-collector-test/1.0", Duration.ofSeconds(5), 10_000_000, 3,
                    Duration.ofMillis(5), Duration.ofMillis(50), 5),
            new OutboundPolicy(List.of(new OutboundPolicy.AllowedHost("localhost", true),
                    new OutboundPolicy.AllowedHost("127.0.0.1", true))),
            new HostThrottle(Duration.ZERO));

    private static URI url(String path) {
        return Loopback.uri(site.getPort(), path);
    }

    private static String listingPage(String stateId) {
        return "<!DOCTYPE html><html lang=\"pl\"><body><div class=\"layout-listing\">"
                + Fixtures.read("mediaexpert/plyty-do-zabudowy.ssr-filters-fragment.html") + "</div>"
                + "<script type=\"ssr-state\" id=\"state\">" + stateId + "</script></body></html>";
    }

    private static void stubHtml(String path, int status, String body) {
        site.stubFor(get(path).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "text/html; charset=utf-8").withBody(body)));
    }

    private static void stubJson(String path, String body) {
        site.stubFor(get(path).willReturn(ok(body).withHeader("Content-Type", "application/json; charset=utf-8")));
    }

    private static void assertOutcome(Runnable scrape, ScrapeOutcome outcome) {
        assertThatThrownBy(scrape::run).isInstanceOfSatisfying(ScrapeException.class,
                e -> assertThat(e.outcome()).isEqualTo(outcome));
    }

    @Nested
    @DisplayName("Media Expert: listing page, then the state document it references")
    class MediaExpert {

        private final MediaExpertAdapter adapter = new MediaExpertAdapter(fetcher);

        @Test
        @DisplayName("two requests on the same host, page then /spark-state/{id}, give the 20 real filters")
        void scrapesThePageAndThenItsStateDocument() {
            stubHtml("/agd-do-zabudowy/plyty-do-zabudowy", 200, listingPage(STATE_ID));
            stubJson("/spark-state/" + STATE_ID, Fixtures.read("mediaexpert/plyty-do-zabudowy.filter-state.json"));

            ScrapedCategory scraped = adapter.scrape(url("/agd-do-zabudowy/plyty-do-zabudowy"));

            List<ExtractedFilter> filters = scraped.filters();
            assertThat(filters).hasSize(20);
            assertThat(filters.get(4).name()).isEqualTo("MARKA");
            assertThat(filters.get(4).attributes()).hasSize(44);
            assertThat(scraped.pageUrl()).as("the listing page, not the state document")
                    .isEqualTo(url("/agd-do-zabudowy/plyty-do-zabudowy"));
            assertThat(site.getAllServeEvents()).extracting(event -> event.getRequest().getUrl())
                    .containsExactlyInAnyOrder("/agd-do-zabudowy/plyty-do-zabudowy", "/spark-state/" + STATE_ID);
        }

        @Test
        @DisplayName("Assignment example served as synthetic fixture: Status and Producent")
        void assignmentExampleThroughTheAdapter() {
            stubHtml("/agd-do-zabudowy/plyty-grzewcze", 200, listingPage("demo-plyty-grzewcze-v1"));
            stubJson("/spark-state/demo-plyty-grzewcze-v1", Fixtures.read("mediaexpert/plyty-grzewcze-state-v1.synthetic.json"));

            List<ExtractedFilter> filters = adapter.scrape(url("/agd-do-zabudowy/plyty-grzewcze")).filters();

            assertThat(names(filters)).containsExactly("Status", "Producent");
            assertThat(named(filters, "Producent").attributes()).first()
                    .isEqualTo(new ExtractedAttribute("Amica", 43));
        }

        @Test
        @DisplayName("a redirected listing still yields its state document and reports the final listing URL")
        void redirectedListingStillYieldsItsStateDocumentAndReportsTheFinalPageUrl() {
            site.stubFor(get("/agd-do-zabudowy/plyty").willReturn(aResponse().withStatus(301)
                    .withHeader("Location", "/agd-do-zabudowy/plyty-do-zabudowy")));
            stubHtml("/agd-do-zabudowy/plyty-do-zabudowy", 200, listingPage(STATE_ID));
            stubJson("/spark-state/" + STATE_ID, Fixtures.read("mediaexpert/plyty-do-zabudowy.filter-state.json"));

            ScrapedCategory scraped = adapter.scrape(url("/agd-do-zabudowy/plyty"));

            assertThat(scraped.filters()).hasSize(20);
            assertThat(scraped.pageUrl()).isEqualTo(url("/agd-do-zabudowy/plyty-do-zabudowy"));
            site.verify(1, getRequestedFor(urlEqualTo("/spark-state/" + STATE_ID)));
        }

        @Test
        @DisplayName("a challenge on the page is BLOCKED after one request; the state is never requested")
        void challengeStopsBeforeTheStateDocument() {
            site.stubFor(get("/agd-do-zabudowy/plyty-grzewcze").willReturn(aResponse().withStatus(403)
                    .withHeader("cf-mitigated", "challenge")
                    .withBody(Fixtures.read("mediaexpert/curl-403-challenge-trimmed.html"))));

            assertOutcome(() -> adapter.scrape(url("/agd-do-zabudowy/plyty-grzewcze")), ScrapeOutcome.BLOCKED);
            site.verify(1, anyRequestedFor(anyUrl()));
        }

        @Test
        @DisplayName("an unknown category redirected to its hub page is NOT_A_LISTING_PAGE")
        void softNotFoundRedirectToTheHubIsNotAListing() {
            site.stubFor(get("/agd-do-zabudowy/plyty-grzewcze").willReturn(aResponse().withStatus(301)
                    .withHeader("Location", "/agd-do-zabudowy")));
            stubHtml("/agd-do-zabudowy", 200, "<html><body><div class=\"layout-category\"><h1>AGD do zabudowy</h1>"
                    + "</div><script type=\"ssr-state\" id=\"state\">hub-1</script></body></html>");

            assertOutcome(() -> adapter.scrape(url("/agd-do-zabudowy/plyty-grzewcze")), ScrapeOutcome.NOT_A_LISTING_PAGE);
            site.verify(0, getRequestedFor(urlPathMatching("/spark-state/.*")));
        }

        @Test
        void missingStateDocumentIsNotFound() {
            stubHtml("/agd-do-zabudowy/plyty-do-zabudowy", 200, listingPage(STATE_ID));
            site.stubFor(get("/spark-state/" + STATE_ID).willReturn(aResponse().withStatus(404)));

            assertOutcome(() -> adapter.scrape(url("/agd-do-zabudowy/plyty-do-zabudowy")), ScrapeOutcome.NOT_FOUND);
        }

        @Test
        void challengedStateDocumentIsBlocked() {
            stubHtml("/agd-do-zabudowy/plyty-do-zabudowy", 200, listingPage(STATE_ID));
            site.stubFor(get("/spark-state/" + STATE_ID).willReturn(aResponse().withStatus(403)
                    .withHeader("cf-mitigated", "challenge")));

            assertOutcome(() -> adapter.scrape(url("/agd-do-zabudowy/plyty-do-zabudowy")), ScrapeOutcome.BLOCKED);
            site.verify(1, getRequestedFor(urlEqualTo("/spark-state/" + STATE_ID)));
        }

        @Test
        void stateDocumentThatIsNotTheFilterStateIsUnrecognised() {
            stubHtml("/agd-do-zabudowy/plyty-do-zabudowy", 200, listingPage(STATE_ID));
            stubJson("/spark-state/" + STATE_ID, "{\"Product:ProductListState.state\":{\"items\":[]}}");

            assertOutcome(() -> adapter.scrape(url("/agd-do-zabudowy/plyty-do-zabudowy")),
                    ScrapeOutcome.UNRECOGNISED_STRUCTURE);
        }

        @Test
        void stateIdThatIsNotAPlainTokenIsNeverRequested() {
            stubHtml("/agd-do-zabudowy/plyty-do-zabudowy", 200, listingPage("../../admin"));

            assertOutcome(() -> adapter.scrape(url("/agd-do-zabudowy/plyty-do-zabudowy")),
                    ScrapeOutcome.UNRECOGNISED_STRUCTURE);
            site.verify(1, anyRequestedFor(anyUrl()));
        }
    }

    @Nested
    @DisplayName("MediaMarkt: one request, filters embedded in the page")
    class MediaMarkt {

        private final MediaMarktAdapter adapter = new MediaMarktAdapter(fetcher);

        @Test
        @DisplayName("the real coffee machine page gives 20 filters after one request")
        void scrapesTheRealPage() {
            stubHtml("/pl/category/ekspresy-cisnieniowe-25687.html", 200,
                    Fixtures.read("mediamarkt/ekspresy-cisnieniowe-25687.preloaded-state-excerpt.html"));

            ScrapedCategory scraped = adapter.scrape(url("/pl/category/ekspresy-cisnieniowe-25687.html"));

            assertThat(scraped.filters()).hasSize(20);
            assertThat(names(scraped.filters()).subList(0, 3)).containsExactly("Promocje i oferty MediaMarkt", "Cena", "Marka");
            assertThat(scraped.pageUrl()).isEqualTo(url("/pl/category/ekspresy-cisnieniowe-25687.html"));
            site.verify(1, anyRequestedFor(anyUrl()));
        }

        @Test
        @DisplayName("a category moved behind a same-host redirect reports the URL it was finally served from")
        void redirectedCategoryReportsItsFinalPageUrl() {
            site.stubFor(get("/pl/category/ekspresy-25687.html").willReturn(aResponse().withStatus(301)
                    .withHeader("Location", "/pl/category/ekspresy-cisnieniowe-25687.html")));
            stubHtml("/pl/category/ekspresy-cisnieniowe-25687.html", 200,
                    Fixtures.read("mediamarkt/ekspresy-cisnieniowe-25687.preloaded-state-excerpt.html"));

            ScrapedCategory scraped = adapter.scrape(url("/pl/category/ekspresy-25687.html"));

            assertThat(scraped.filters()).hasSize(20);
            assertThat(scraped.pageUrl()).isEqualTo(url("/pl/category/ekspresy-cisnieniowe-25687.html"));
        }

        @Test
        @DisplayName("the real 404 page is NOT_FOUND although it embeds facets: []")
        void notFoundStatusWinsOverTheEmbeddedEmptyFacets() {
            stubHtml("/pl/category/nieistniejaca-kategoria-99999999.html", 404,
                    Fixtures.read("mediamarkt/not-found-404.preloaded-state-excerpt.html"));

            assertOutcome(() -> adapter.scrape(url("/pl/category/nieistniejaca-kategoria-99999999.html")),
                    ScrapeOutcome.NOT_FOUND);
        }

        @Test
        @DisplayName("the 404 body served with 200 is still not an empty success")
        void notFoundBodyWithOkStatusIsUnrecognised() {
            stubHtml("/pl/category/x.html", 200, Fixtures.read("mediamarkt/not-found-404.preloaded-state-excerpt.html"));

            assertOutcome(() -> adapter.scrape(url("/pl/category/x.html")), ScrapeOutcome.UNRECOGNISED_STRUCTURE);
        }
    }
}
