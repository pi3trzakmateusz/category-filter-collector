package com.filtercollector.scraping.http;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.support.Fixtures;
import com.filtercollector.support.Loopback;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.sun.management.HotSpotDiagnosticMXBean;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

class HttpFetcherTest {

    private static final String USER_AGENT = "category-filter-collector-test/1.0";
    private static final String ACCEPT = "text/html,application/json;q=0.9,*/*;q=0.8";

    @RegisterExtension
    static WireMockExtension site = WireMockExtension.newInstance()
            .options(Loopback.wireMock())
            .build();

    @BeforeAll
    static void localhostReachesTheFixtureSite() throws UnknownHostException {
        Loopback.requireLocalhostResolvesToAddress();
    }

    private static OutboundPolicy fixturePolicy() {
        return new OutboundPolicy(List.of(
                new OutboundPolicy.AllowedHost("localhost", true),
                new OutboundPolicy.AllowedHost("127.0.0.1", true)));
    }

    private static HttpFetcher.Settings settings(Duration timeout, int maxBodySize, int maxAttempts,
                                                 Duration initialBackoff, Duration maxRetryAfter) {
        return new HttpFetcher.Settings(USER_AGENT, timeout, maxBodySize, maxAttempts, initialBackoff, maxRetryAfter, 5);
    }

    private static HttpFetcher fetcher() {
        return new HttpFetcher(settings(Duration.ofSeconds(5), 1_000_000, 3, Duration.ofMillis(5), Duration.ofMillis(200)),
                fixturePolicy(), new HostThrottle(Duration.ZERO));
    }

    private static HttpFetcher fetcher(HttpFetcher.Settings settings) {
        return new HttpFetcher(settings, fixturePolicy(), new HostThrottle(Duration.ZERO));
    }

    private static URI url(String path) {
        return URI.create("http://localhost:" + site.getPort() + path);
    }

    private static void assertFails(HttpFetcher fetcher, URI uri, ScrapeOutcome outcome, Integer httpStatus) {
        assertFails(fetcher, uri, e -> {
            assertThat(e.outcome()).isEqualTo(outcome);
            assertThat(e.httpStatus()).isEqualTo(httpStatus);
        });
    }

    private static void assertFails(HttpFetcher fetcher, URI uri, Consumer<ScrapeException> requirements) {
        assertThatThrownBy(() -> fetcher.get(uri)).isInstanceOfSatisfying(ScrapeException.class, requirements::accept);
    }

    @Test
    void successfulPageIsReturnedWithItsStatusBodyAndUri() {
        site.stubFor(get("/pl/category/x.html").willReturn(ok("<html>ok</html>")
                .withHeader("Content-Type", "text/html; charset=utf-8")));

        FetchedPage page = fetcher().get(url("/pl/category/x.html"));

        assertThat(page.status()).isEqualTo(200);
        assertThat(page.body()).isEqualTo("<html>ok</html>");
        assertThat(page.finalUri()).isEqualTo(url("/pl/category/x.html"));
        assertThat(page.toString()).doesNotContain("<html>ok</html>");
    }

    @Test
    @DisplayName("every request carries the configured honest User-Agent and Accept header")
    void requestsCarryTheConfiguredUserAgent() {
        site.stubFor(get("/page").willReturn(ok("x")));

        fetcher().get(url("/page"));

        site.verify(1, getRequestedFor(urlEqualTo("/page"))
                .withHeader("User-Agent", equalTo(USER_AGENT))
                .withHeader("Accept", equalTo(ACCEPT)));
    }

    @Test
    void noCookiesAreCarriedOverBetweenRequests() {
        site.stubFor(get("/cookie").inScenario("cookies").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503).withHeader("Set-Cookie", "session=abc; Path=/"))
                .willSetStateTo("second"));
        site.stubFor(get("/cookie").inScenario("cookies").whenScenarioStateIs("second").willReturn(ok("x")));

        fetcher().get(url("/cookie"));

        site.verify(2, getRequestedFor(urlEqualTo("/cookie")).withHeader("Cookie", absent()));
    }

    @Nested
    @DisplayName("Anti-bot challenge")
    class Challenge {

        @Test
        @DisplayName("real 403 challenge with cf-mitigated header is BLOCKED after exactly one request")
        void realChallengeIsBlockedWithoutRetry() {
            site.stubFor(get("/agd-do-zabudowy/plyty-grzewcze").willReturn(aResponse().withStatus(403)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withHeader("cf-mitigated", "challenge")
                    .withHeader("Server", "cloudflare")
                    .withBody(Fixtures.read("mediaexpert/curl-403-challenge-trimmed.html"))));

            assertFails(fetcher(), url("/agd-do-zabudowy/plyty-grzewcze"), e -> {
                assertThat(e.outcome()).isEqualTo(ScrapeOutcome.BLOCKED);
                assertThat(e.httpStatus()).isEqualTo(403);
                assertThat(e.getMessage()).doesNotContain("Enable JavaScript").doesNotContain("<html");
            });
            site.verify(1, getRequestedFor(urlEqualTo("/agd-do-zabudowy/plyty-grzewcze")));
        }

        @ParameterizedTest(name = "HTTP {0} with the challenge body only")
        @ValueSource(ints = {403, 429, 503})
        void challengeBodyMarkerWithoutHeaderIsBlockedWithoutRetry(int status) {
            site.stubFor(get("/c").willReturn(aResponse().withStatus(status)
                    .withBody(Fixtures.read("mediaexpert/curl-403-challenge-trimmed.html"))));

            assertFails(fetcher(), url("/c"), ScrapeOutcome.BLOCKED, status);
            site.verify(1, getRequestedFor(urlEqualTo("/c")));
        }

        @ParameterizedTest(name = "HTTP {0} with cf-mitigated header only")
        @ValueSource(ints = {429, 503})
        void challengeHeaderOnRetryableStatusIsBlockedWithoutRetry(int status) {
            site.stubFor(get("/c").willReturn(aResponse().withStatus(status).withHeader("cf-mitigated", "challenge")));

            assertFails(fetcher(), url("/c"), ScrapeOutcome.BLOCKED, status);
            site.verify(1, getRequestedFor(urlEqualTo("/c")));
        }

        @Test
        void normalPageThatLoadsTheChallengePlatformScriptIsNotBlocked() {
            String body = "<html><body><script>window.__PRELOADED_STATE__ = {};</script>"
                    + "<script>var u='/cdn-cgi/challenge-platform/scripts/jsd/main.js?ray=1';</script></body></html>";
            site.stubFor(get("/mm").willReturn(ok(body)));

            assertThat(fetcher().get(url("/mm")).body()).isEqualTo(body);
        }

        @Test
        void forbiddenWithoutChallengeMarkersIsAnHttpErrorWithoutRetry() {
            site.stubFor(get("/f").willReturn(aResponse().withStatus(403).withBody("<html>Forbidden</html>")));

            assertFails(fetcher(), url("/f"), ScrapeOutcome.HTTP_ERROR, 403);
            site.verify(1, getRequestedFor(urlEqualTo("/f")));
        }
    }

    @Nested
    @DisplayName("Not found")
    class NotFound {

        @Test
        @DisplayName("the real MediaMarkt 404 page (which still embeds facets: []) is NOT_FOUND after one request")
        void notFoundIsReportedBeforeAnyParsing() {
            site.stubFor(get("/pl/category/nieistniejaca-kategoria-99999999.html").willReturn(aResponse().withStatus(404)
                    .withHeader("Content-Type", "text/html; charset=utf-8")
                    .withBody(Fixtures.read("mediamarkt/not-found-404.preloaded-state-excerpt.html"))));

            assertFails(fetcher(), url("/pl/category/nieistniejaca-kategoria-99999999.html"), ScrapeOutcome.NOT_FOUND, 404);
            site.verify(1, getRequestedFor(urlEqualTo("/pl/category/nieistniejaca-kategoria-99999999.html")));
        }

        @Test
        void goneIsNotFound() {
            site.stubFor(get("/gone").willReturn(aResponse().withStatus(410)));

            assertFails(fetcher(), url("/gone"), ScrapeOutcome.NOT_FOUND, 410);
            site.verify(1, getRequestedFor(urlEqualTo("/gone")));
        }

        @ParameterizedTest(name = "HTTP {0}")
        @ValueSource(ints = {400, 401, 405, 418})
        void otherClientErrorsAreHttpErrorsWithoutRetry(int status) {
            site.stubFor(get("/e").willReturn(aResponse().withStatus(status)));

            assertFails(fetcher(), url("/e"), ScrapeOutcome.HTTP_ERROR, status);
            site.verify(1, getRequestedFor(urlEqualTo("/e")));
        }
    }

    @Nested
    @DisplayName("Bounded retries")
    class Retries {

        private void stubSequence(String path, int... statuses) {
            String state = Scenario.STARTED;
            for (int i = 0; i < statuses.length; i++) {
                String next = "step-" + (i + 1);
                site.stubFor(get(path).inScenario(path).whenScenarioStateIs(state)
                        .willReturn(aResponse().withStatus(statuses[i]).withBody("attempt " + (i + 1)))
                        .willSetStateTo(next));
                state = next;
            }
        }

        @Test
        @DisplayName("503, 503, 200 succeeds after exactly 3 requests")
        void succeedsOnTheThirdAttempt() {
            stubSequence("/flaky", 503, 503, 200);

            FetchedPage page = fetcher().get(url("/flaky"));

            assertThat(page.body()).isEqualTo("attempt 3");
            site.verify(3, getRequestedFor(urlEqualTo("/flaky")));
        }

        @Test
        @DisplayName("503 three times is HTTP_ERROR after exactly 3 requests")
        void givesUpAfterThreeServerErrors() {
            site.stubFor(get("/down").willReturn(aResponse().withStatus(503)));

            assertFails(fetcher(), url("/down"), ScrapeOutcome.HTTP_ERROR, 503);
            site.verify(3, getRequestedFor(urlEqualTo("/down")));
        }

        @ParameterizedTest(name = "HTTP {0}")
        @ValueSource(ints = {500, 502, 504, 429})
        void serverErrorsAndRateLimitsAreRetriedThenReported(int status) {
            site.stubFor(get("/s").willReturn(aResponse().withStatus(status)));

            assertFails(fetcher(), url("/s"), ScrapeOutcome.HTTP_ERROR, status);
            site.verify(3, getRequestedFor(urlEqualTo("/s")));
        }

        @Test
        void maxAttemptsOfOneMeansNoRetry() {
            site.stubFor(get("/s").willReturn(aResponse().withStatus(503)));
            HttpFetcher once = fetcher(settings(Duration.ofSeconds(5), 1_000_000, 1, Duration.ZERO, Duration.ZERO));

            assertFails(once, url("/s"), ScrapeOutcome.HTTP_ERROR, 503);
            site.verify(1, getRequestedFor(urlEqualTo("/s")));
        }

        @Test
        void backoffDoublesBetweenAttempts() {
            site.stubFor(get("/down").willReturn(aResponse().withStatus(503)));
            HttpFetcher slowBackoff = fetcher(settings(Duration.ofSeconds(5), 1_000_000, 3, Duration.ofMillis(150),
                    Duration.ZERO));
            long start = System.nanoTime();

            assertFails(slowBackoff, url("/down"), ScrapeOutcome.HTTP_ERROR, 503);

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(450));
            site.verify(3, getRequestedFor(urlEqualTo("/down")));
        }

        @Test
        void retryAfterIsHonouredWhenBelowTheCap() {
            stubSequenceWithRetryAfter("/limited", "1");
            HttpFetcher fetcher = fetcher(settings(Duration.ofSeconds(5), 1_000_000, 3, Duration.ofMillis(1),
                    Duration.ofSeconds(5)));
            long start = System.nanoTime();

            assertThat(fetcher.get(url("/limited")).body()).isEqualTo("ok");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofSeconds(1));
            site.verify(2, getRequestedFor(urlEqualTo("/limited")));
        }

        @Test
        void retryAfterIsCappedByTheConfiguredMaximum() {
            stubSequenceWithRetryAfter("/limited", "3600");
            HttpFetcher fetcher = fetcher(settings(Duration.ofSeconds(5), 1_000_000, 3, Duration.ofMillis(1),
                    Duration.ofMillis(200)));
            long start = System.nanoTime();

            assertThat(fetcher.get(url("/limited")).body()).isEqualTo("ok");

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isGreaterThanOrEqualTo(Duration.ofMillis(200))
                    .isLessThan(Duration.ofSeconds(30));
            site.verify(2, getRequestedFor(urlEqualTo("/limited")));
        }

        @Test
        void retryAfterInDateFormIsIgnoredAndTheBackoffApplies() {
            stubSequenceWithRetryAfter("/limited", "Wed, 21 Oct 2099 07:28:00 GMT");

            assertThat(fetcher().get(url("/limited")).body()).isEqualTo("ok");
            site.verify(2, getRequestedFor(urlEqualTo("/limited")));
        }

        private void stubSequenceWithRetryAfter(String path, String retryAfter) {
            site.stubFor(get(path).inScenario(path).whenScenarioStateIs(Scenario.STARTED)
                    .willReturn(aResponse().withStatus(429).withHeader("Retry-After", retryAfter))
                    .willSetStateTo("open"));
            site.stubFor(get(path).inScenario(path).whenScenarioStateIs("open").willReturn(ok("ok")));
        }
    }

    @Nested
    @DisplayName("Network failures")
    class NetworkFailures {

        private final HttpFetcher impatient = fetcher(settings(Duration.ofMillis(300), 1_000_000, 3, Duration.ofMillis(5),
                Duration.ZERO));

        @Test
        @DisplayName("a response slower than the timeout is NETWORK_ERROR after exactly 3 requests")
        void slowResponseTimesOutAfterBoundedRetries() {
            site.stubFor(get("/slow").willReturn(ok("late").withFixedDelay(2_000)));

            assertFails(impatient, url("/slow"), ScrapeOutcome.NETWORK_ERROR, null);
            site.verify(3, getRequestedFor(urlEqualTo("/slow")));
        }

        @Test
        void bodyThatTricklesInSlowerThanTheTimeoutIsANetworkError() {
            site.stubFor(get("/trickle").willReturn(ok("x".repeat(3_000)).withChunkedDribbleDelay(3, 3_000)));

            assertFails(impatient, url("/trickle"), ScrapeOutcome.NETWORK_ERROR, null);
            site.verify(3, getRequestedFor(urlEqualTo("/trickle")));
        }

        @Test
        @DisplayName("a body that stalls after the headers is cut off at the deadline, not when the server gives up")
        void stalledBodyIsCutOffAtTheDeadline() throws Exception {
            HttpFetcher once = fetcher(settings(Duration.ofMillis(500), 1_000_000, 1, Duration.ZERO, Duration.ZERO));
            try (StallingServer server = new StallingServer(Duration.ofSeconds(8))) {
                long start = System.nanoTime();

                assertFails(once, Loopback.uri(server.port(), "/stall"), ScrapeOutcome.NETWORK_ERROR, null);

                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
            }
        }

        @Test
        void connectionResetIsRetriedThenReported() {
            site.stubFor(get("/reset").willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

            assertFails(impatient, url("/reset"), ScrapeOutcome.NETWORK_ERROR, null);
            site.verify(3, getRequestedFor(urlEqualTo("/reset")));
        }

        @Test
        void emptyResponseIsRetriedThenReported() {
            site.stubFor(get("/empty").willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

            assertFails(impatient, url("/empty"), ScrapeOutcome.NETWORK_ERROR, null);
            site.verify(3, getRequestedFor(urlEqualTo("/empty")));
        }

        @Test
        void refusedConnectionIsANetworkError() throws IOException {
            int closedPort;
            try (ServerSocket socket = Loopback.serverSocket()) {
                closedPort = socket.getLocalPort();
            }

            assertFails(impatient, Loopback.uri(closedPort, "/x"), ScrapeOutcome.NETWORK_ERROR, null);
        }

        @Test
        void recoversWhenTheConnectionWorksAgain() {
            site.stubFor(get("/blip").inScenario("blip").whenScenarioStateIs(Scenario.STARTED)
                    .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)).willSetStateTo("up"));
            site.stubFor(get("/blip").inScenario("blip").whenScenarioStateIs("up").willReturn(ok("back")));

            assertThat(fetcher().get(url("/blip")).body()).isEqualTo("back");
            site.verify(2, getRequestedFor(urlEqualTo("/blip")));
        }
    }

    @Nested
    @DisplayName("The per-host politeness wait is not part of the request deadline")
    class PolitenessWait {

        private HttpFetcher polite(Duration timeout, Duration minDelayPerHost) {
            return new HttpFetcher(settings(timeout, 1_000_000, 3, Duration.ofMillis(5), Duration.ZERO),
                    fixturePolicy(), new HostThrottle(minDelayPerHost));
        }

        @Test
        @DisplayName("a delay longer than the timeout: two consecutive fetches both succeed, one request each, spaced by the delay")
        void delayLongerThanTheTimeoutDoesNotFailTheNextFetch() {
            site.stubFor(get("/t").willReturn(ok("x")));
            HttpFetcher fetcher = polite(Duration.ofSeconds(1), Duration.ofMillis(1_500));
            long start = System.nanoTime();

            assertThat(fetcher.get(url("/t")).body()).isEqualTo("x");
            assertThat(fetcher.get(url("/t")).body()).isEqualTo("x");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(1_500));
            site.verify(2, getRequestedFor(urlEqualTo("/t")));
        }

        @Test
        @DisplayName("two same-host redirect hops, each waiting a delay close to the timeout, still reach the page")
        void redirectHopsWaitForTheirTurnWithoutConsumingTheDeadline() {
            site.stubFor(get("/a").willReturn(aResponse().withStatus(301).withHeader("Location", "/b")));
            site.stubFor(get("/b").willReturn(aResponse().withStatus(302).withHeader("Location", "/c")));
            site.stubFor(get("/c").willReturn(ok("arrived")));
            HttpFetcher fetcher = polite(Duration.ofSeconds(1), Duration.ofMillis(900));
            long start = System.nanoTime();

            FetchedPage page = fetcher.get(url("/a"));

            assertThat(page.body()).isEqualTo("arrived");
            assertThat(page.finalUri()).isEqualTo(url("/c"));
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(1_800));
            site.verify(1, getRequestedFor(urlEqualTo("/a")));
            site.verify(1, getRequestedFor(urlEqualTo("/b")));
            site.verify(1, getRequestedFor(urlEqualTo("/c")));
        }

        @Test
        @DisplayName("shutdown: a fetch waiting for its politeness slot stops when interrupted and sends no request")
        void interruptDuringThePolitenessWaitStopsTheFetch() throws Exception {
            site.stubFor(get("/t").willReturn(ok("x")));
            HttpFetcher fetcher = polite(Duration.ofSeconds(5), Duration.ofSeconds(60));
            fetcher.get(url("/t"));
            AtomicReference<Throwable> failure = new AtomicReference<>();
            AtomicBoolean interruptFlagKept = new AtomicBoolean();
            Thread worker = Thread.ofPlatform().start(() -> {
                try {
                    fetcher.get(url("/t"));
                } catch (RuntimeException e) {
                    failure.set(e);
                    interruptFlagKept.set(Thread.currentThread().isInterrupted());
                }
            });

            Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> worker.getState() == Thread.State.TIMED_WAITING);
            worker.interrupt();
            worker.join(Duration.ofSeconds(10));

            assertThat(worker.isAlive()).isFalse();
            assertThat(failure.get()).isNotNull().isNotInstanceOf(ScrapeException.class);
            assertThat(interruptFlagKept).isTrue();
            site.verify(1, getRequestedFor(urlEqualTo("/t")));
        }
    }

    @Nested
    @DisplayName("Redirects")
    @ExtendWith(OutputCaptureExtension.class)
    class Redirects {

        @ParameterizedTest(name = "HTTP {0}")
        @ValueSource(ints = {301, 302, 303, 307, 308})
        void sameHostRedirectIsFollowedAndTheFinalUriRecorded(int status) {
            site.stubFor(get("/old").willReturn(aResponse().withStatus(status).withHeader("Location", "/new")));
            site.stubFor(get("/new").willReturn(ok("moved")));

            FetchedPage page = fetcher().get(url("/old"));

            assertThat(page.body()).isEqualTo("moved");
            assertThat(page.finalUri()).isEqualTo(url("/new"));
        }

        @Test
        @DisplayName("every followed hop is logged at INFO with its source and target")
        void eachFollowedHopIsLoggedAtInfo(CapturedOutput output) {
            site.stubFor(get("/a").willReturn(aResponse().withStatus(301).withHeader("Location", "/b")));
            site.stubFor(get("/b").willReturn(aResponse().withStatus(302).withHeader("Location", "/c")));
            site.stubFor(get("/c").willReturn(ok("arrived")));

            fetcher().get(url("/a"));

            assertThat(output.getAll())
                    .containsPattern("INFO.*Following HTTP 301 redirect from " + Pattern.quote(url("/a") + " to " + url("/b")))
                    .containsPattern("INFO.*Following HTTP 302 redirect from " + Pattern.quote(url("/b") + " to " + url("/c")));
        }

        @Test
        void relativeLocationIsResolvedAgainstTheCurrentUri() {
            site.stubFor(get("/a/b/start").willReturn(aResponse().withStatus(302).withHeader("Location", "../c/end")));
            site.stubFor(get("/a/c/end").willReturn(ok("end")));

            assertThat(fetcher().get(url("/a/b/start")).finalUri()).isEqualTo(url("/a/c/end"));
        }

        @Test
        void fragmentOfTheLocationIsNotPartOfTheFinalUri() {
            site.stubFor(get("/start").willReturn(aResponse().withStatus(302).withHeader("Location", "/end#filters")));
            site.stubFor(get("/end").willReturn(ok("end")));

            assertThat(fetcher().get(url("/start")).finalUri()).isEqualTo(url("/end"));
        }

        @Test
        @DisplayName("a redirect to another host is rejected and the target receives no request")
        void redirectToAnotherHostIsRejectedWithoutRequestingIt() {
            String target = "http://127.0.0.1:" + site.getPort() + "/elsewhere";
            site.stubFor(get("/start").willReturn(aResponse().withStatus(302).withHeader("Location", target)));
            site.stubFor(get("/elsewhere").willReturn(ok("must not be fetched")));

            assertFails(fetcher(), url("/start"), ScrapeOutcome.REDIRECT_REJECTED, 302);
            site.verify(1, getRequestedFor(urlEqualTo("/start")));
            site.verify(0, getRequestedFor(urlEqualTo("/elsewhere")));
        }

        @Test
        void redirectToAHostOutsideTheAllowListIsRejected() {
            site.stubFor(get("/start").willReturn(aResponse().withStatus(301)
                    .withHeader("Location", "https://attacker.example/steal")));

            assertFails(fetcher(), url("/start"), ScrapeOutcome.REDIRECT_REJECTED, 301);
        }

        @Test
        void redirectWithUserInfoIsRejected() {
            site.stubFor(get("/start").willReturn(aResponse().withStatus(302)
                    .withHeader("Location", "http://user:secret@localhost:" + site.getPort() + "/end")));
            site.stubFor(get("/end").willReturn(ok("end")));

            assertFails(fetcher(), url("/start"), ScrapeOutcome.REDIRECT_REJECTED, 302);
            site.verify(0, getRequestedFor(urlEqualTo("/end")));
        }

        @Test
        void redirectWithAnUnparseableLocationIsRejected() {
            site.stubFor(get("/start").willReturn(aResponse().withStatus(302).withHeader("Location", "/a b|<c>")));

            assertFails(fetcher(), url("/start"), ScrapeOutcome.REDIRECT_REJECTED, 302);
            site.verify(1, anyRequestedFor(anyUrl()));
        }

        @Test
        void redirectWithoutLocationIsRejected() {
            site.stubFor(get("/start").willReturn(aResponse().withStatus(302)));

            assertFails(fetcher(), url("/start"), ScrapeOutcome.REDIRECT_REJECTED, 302);
            site.verify(1, getRequestedFor(urlEqualTo("/start")));
        }

        @Test
        void fiveRedirectsAreFollowed() {
            for (int i = 0; i < 5; i++) {
                site.stubFor(get("/hop" + i).willReturn(aResponse().withStatus(302).withHeader("Location", "/hop" + (i + 1))));
            }
            site.stubFor(get("/hop5").willReturn(ok("arrived")));

            assertThat(fetcher().get(url("/hop0")).body()).isEqualTo("arrived");
        }

        @Test
        void sixthRedirectIsRejectedAndItsTargetNeverRequested() {
            for (int i = 0; i < 6; i++) {
                site.stubFor(get("/hop" + i).willReturn(aResponse().withStatus(302).withHeader("Location", "/hop" + (i + 1))));
            }
            site.stubFor(get("/hop6").willReturn(ok("too far")));

            assertFails(fetcher(), url("/hop0"), ScrapeOutcome.REDIRECT_REJECTED, 302);
            site.verify(6, getRequestedFor(urlPathMatching("/hop[0-5]")));
            site.verify(0, getRequestedFor(urlEqualTo("/hop6")));
        }

        @Test
        void redirectLoopIsBounded() {
            site.stubFor(get("/loop").willReturn(aResponse().withStatus(302).withHeader("Location", "/loop")));

            assertFails(fetcher(), url("/loop"), ScrapeOutcome.REDIRECT_REJECTED, 302);
            site.verify(6, getRequestedFor(urlEqualTo("/loop")));
        }

        @Test
        void soft404RedirectToAHubPageOnTheSameHostIsFollowed() {
            site.stubFor(get("/agd-do-zabudowy/plyty-grzewcze").willReturn(aResponse().withStatus(301)
                    .withHeader("Location", "/agd-do-zabudowy")));
            site.stubFor(get("/agd-do-zabudowy").willReturn(ok("<div class=\"layout-category\"></div>")));

            FetchedPage page = fetcher().get(url("/agd-do-zabudowy/plyty-grzewcze"));

            assertThat(page.finalUri()).isEqualTo(url("/agd-do-zabudowy"));
        }
    }

    @Nested
    @DisplayName("Body size and decoding")
    class BodyHandling {

        @Test
        void bodyAboveTheLimitIsTooLargeAndNotRetried() {
            site.stubFor(get("/big").willReturn(ok("x".repeat(1_001))));
            HttpFetcher capped = fetcher(settings(Duration.ofSeconds(5), 1_000, 3, Duration.ofMillis(5), Duration.ZERO));

            assertFails(capped, url("/big"), ScrapeOutcome.RESPONSE_TOO_LARGE, 200);
            site.verify(1, getRequestedFor(urlEqualTo("/big")));
        }

        @Test
        void bodyExactlyAtTheLimitIsAccepted() {
            site.stubFor(get("/edge").willReturn(ok("x".repeat(1_000))));
            HttpFetcher capped = fetcher(settings(Duration.ofSeconds(5), 1_000, 3, Duration.ofMillis(5), Duration.ZERO));

            assertThat(capped.get(url("/edge")).body()).hasSize(1_000);
        }

        @Test
        void pageOfRealMediaMarktSizeIsAcceptedUnderTheDefaultLimit() {
            String page = "<html>" + "a".repeat(2_400_000) + "</html>";
            site.stubFor(get("/large").willReturn(ok(page)));
            HttpFetcher defaults = fetcher(settings(Duration.ofSeconds(10), 10 * 1024 * 1024, 3, Duration.ofMillis(5),
                    Duration.ZERO));

            assertThat(defaults.get(url("/large")).body()).hasSize(page.length());
        }

        @Test
        void gzipBodyIsDecoded() {
            site.stubFor(get("/gz").willReturn(ok().withHeader("Content-Encoding", "gzip")
                    .withHeader("Content-Type", "application/json; charset=utf-8")
                    .withBody(gzip("{\"name\":\"Żeliwny\"}".getBytes(StandardCharsets.UTF_8)))));

            assertThat(fetcher().get(url("/gz")).body()).isEqualTo("{\"name\":\"Żeliwny\"}");
        }

        @Test
        void sizeLimitAppliesToTheDecodedBodySoGzipBombsAreStopped() {
            byte[] bomb = gzip("a".repeat(5_000_000).getBytes(StandardCharsets.US_ASCII));
            assertThat(bomb.length).isLessThan(100_000);
            site.stubFor(get("/bomb").willReturn(ok().withHeader("Content-Encoding", "gzip").withBody(bomb)));

            assertFails(fetcher(), url("/bomb"), ScrapeOutcome.RESPONSE_TOO_LARGE, 200);
        }

        @Test
        void charsetFromContentTypeIsUsed() {
            Charset latin2 = Charset.forName("ISO-8859-2");
            site.stubFor(get("/latin2").willReturn(ok().withHeader("Content-Type", "text/html; charset=ISO-8859-2")
                    .withBody("Płyty grzewcze: Żeliwny".getBytes(latin2))));

            assertThat(fetcher().get(url("/latin2")).body()).isEqualTo("Płyty grzewcze: Żeliwny");
        }

        @Test
        void bodyWithoutCharsetIsDecodedAsUtf8() {
            site.stubFor(get("/state").willReturn(ok().withHeader("Content-Type", "application/json")
                    .withBody("{\"name\":\"ŁĄCZENIE PÓL GRZEJNYCH\"}".getBytes(StandardCharsets.UTF_8))));

            assertThat(fetcher().get(url("/state")).body()).isEqualTo("{\"name\":\"ŁĄCZENIE PÓL GRZEJNYCH\"}");
        }

        private static byte[] gzip(byte[] data) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
                gzip.write(data);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return out.toByteArray();
        }
    }

    @Nested
    @DisplayName("Outbound policy applied before the first request")
    class Policy {

        @Test
        void hostOutsideTheAllowListIsNeverRequested() {
            assertThatThrownBy(() -> fetcher().get(URI.create("https://not-configured.example/page")))
                    .isInstanceOf(ScrapeException.class)
                    .hasMessageContaining("not-configured.example");
        }

        @Test
        void normalHostResolvingToLoopbackIsRefused() {
            HttpFetcher strict = new HttpFetcher(
                    settings(Duration.ofSeconds(2), 1_000_000, 3, Duration.ofMillis(5), Duration.ZERO),
                    new OutboundPolicy(List.of(new OutboundPolicy.AllowedHost("localhost", false))),
                    new HostThrottle(Duration.ZERO));

            assertThatThrownBy(() -> strict.get(URI.create("https://localhost/pl/category/x.html")))
                    .isInstanceOf(ScrapeException.class)
                    .hasMessageContaining("non-public");
        }

        @Test
        void normalHostOverPlainHttpIsNeverRequested() {
            HttpFetcher strict = new HttpFetcher(
                    settings(Duration.ofSeconds(2), 1_000_000, 3, Duration.ofMillis(5), Duration.ZERO),
                    new OutboundPolicy(List.of(new OutboundPolicy.AllowedHost("localhost", false))),
                    new HostThrottle(Duration.ZERO));
            site.stubFor(get("/x").willReturn(ok("x")));

            assertThatThrownBy(() -> strict.get(url("/x"))).isInstanceOf(ScrapeException.class);
            site.verify(0, getRequestedFor(urlEqualTo("/x")));
        }
    }

    @Nested
    @DisplayName("Shutdown with a request in flight")
    class RequestInFlight {

        private static final Duration DEADLINE = Duration.ofSeconds(60);
        private static final Duration PROMPTLY = Duration.ofSeconds(10);

        @ParameterizedTest(name = "server stalls {0}")
        @EnumSource(Stall.class)
        @DisplayName("an interrupted caller stops promptly, keeps its interrupt flag, gets no NETWORK_ERROR or retry, "
                + "and the connection is closed")
        void interruptWithARequestInFlightStopsTheFetchAndReleasesTheConnection(Stall stall, @TempDir Path dumps)
                throws Exception {
            HttpFetcher patient = fetcher(settings(DEADLINE, 1_000_000, 3, Duration.ZERO, Duration.ZERO));
            RequestThreads requestThreads = new RequestThreads(dumps);
            assertThat(requestThreads.anyReadingABody()).as("no earlier request is still reading a body").isFalse();
            try (HoldingServer server = new HoldingServer(stall, DEADLINE.multipliedBy(2))) {
                AtomicReference<Throwable> failure = new AtomicReference<>();
                AtomicBoolean interruptFlagKept = new AtomicBoolean();
                AtomicLong stoppedAt = new AtomicLong();
                Thread worker = Thread.ofPlatform().start(() -> {
                    try {
                        patient.get(server.uri());
                    } catch (RuntimeException e) {
                        failure.set(e);
                        interruptFlagKept.set(Thread.currentThread().isInterrupted());
                    } finally {
                        stoppedAt.set(System.nanoTime());
                    }
                });
                assertThat(server.awaitRequestInFlight(PROMPTLY)).as("the request reached the server").isTrue();
                Awaitility.await().pollDelay(Duration.ZERO).atMost(PROMPTLY)
                        .until(() -> worker.getState() == Thread.State.TIMED_WAITING);
                if (stall == Stall.IN_THE_BODY) {
                    Awaitility.await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(10)).atMost(PROMPTLY)
                            .until(requestThreads::anyReadingABody);
                }

                long interruptedAt = System.nanoTime();
                worker.interrupt();
                worker.join(PROMPTLY);

                assertThat(worker.isAlive()).as("the fetch stopped well before the %s deadline", DEADLINE).isFalse();
                assertThat(Duration.ofNanos(stoppedAt.get() - interruptedAt)).isLessThan(PROMPTLY);
                assertThat(failure.get())
                        .isInstanceOf(IllegalStateException.class)
                        .isNotInstanceOf(ScrapeException.class)
                        .hasMessageContaining("Interrupted while requesting " + server.uri())
                        .hasCauseInstanceOf(InterruptedException.class);
                assertThat(interruptFlagKept).as("interrupt flag still set when the caller sees the failure").isTrue();
                assertThat(server.awaitClientClose(PROMPTLY))
                        .as("the server observed the client closing the connection").isTrue();
                assertThat(server.requests()).as("an interrupted request is not retried").isEqualTo(1);
            }
        }
    }

    enum Stall {
        BEFORE_THE_HEADERS,
        IN_THE_BODY
    }

    private static final class RequestThreads {
        private final Path directory;
        private final AtomicInteger dumps = new AtomicInteger();

        RequestThreads(Path directory) {
            this.directory = directory;
        }

        boolean anyReadingABody() throws IOException {
            Path dump = directory.resolve("threads-" + dumps.incrementAndGet() + ".txt");
            ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class)
                    .dumpThreads(dump.toString(), HotSpotDiagnosticMXBean.ThreadDumpFormat.TEXT_PLAIN);
            return Arrays.stream(Files.readString(dump).split("\\R\\R"))
                    .filter(thread -> thread.contains("\"http-request\" virtual"))
                    .anyMatch(thread -> thread.contains("HttpFetcher.execute(") && thread.contains("Response.readFully("));
        }
    }

    private static final class HoldingServer implements AutoCloseable {
        private final ServerSocket socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        private final Stall stall;
        private final Duration hold;
        private final AtomicInteger requests = new AtomicInteger();
        private final CountDownLatch requestInFlight = new CountDownLatch(1);
        private final CountDownLatch clientClosed = new CountDownLatch(1);
        private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
        private volatile boolean stopping;

        HoldingServer(Stall stall, Duration hold) throws IOException {
            this.stall = stall;
            this.hold = hold;
            Thread.ofPlatform().daemon().start(this::acceptAll);
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/held");
        }

        boolean awaitRequestInFlight(Duration timeout) throws InterruptedException {
            return requestInFlight.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }

        boolean awaitClientClose(Duration timeout) throws InterruptedException {
            return clientClosed.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }

        int requests() {
            return requests.get();
        }

        private void acceptAll() {
            while (!socket.isClosed()) {
                try {
                    Socket client = socket.accept();
                    clients.add(client);
                    Thread.ofPlatform().daemon().start(() -> serve(client));
                } catch (IOException e) {
                    return;
                }
            }
        }

        private void serve(Socket client) {
            try (client) {
                client.setSoTimeout(Math.toIntExact(hold.toMillis()));
                InputStream in = client.getInputStream();
                skipRequestHead(in);
                requests.incrementAndGet();
                if (stall == Stall.IN_THE_BODY) {
                    OutputStream out = client.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 10000\r\n\r\n"
                            + "<html>").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
                requestInFlight.countDown();
                while (in.read() != -1) {
                }
                clientClosed.countDown();
            } catch (SocketTimeoutException e) {
            } catch (IOException e) {
                if (!stopping) {
                    clientClosed.countDown();
                }
            }
        }

        private static void skipRequestHead(InputStream in) throws IOException {
            byte[] end = {'\r', '\n', '\r', '\n'};
            int matched = 0;
            int b;
            while (matched < end.length && (b = in.read()) != -1) {
                matched = b == end[matched] ? matched + 1 : (b == '\r' ? 1 : 0);
            }
        }

        @Override
        public void close() throws IOException {
            stopping = true;
            socket.close();
            for (Socket client : clients) {
                client.close();
            }
        }
    }

    private static final class StallingServer implements AutoCloseable {
        private final ServerSocket socket = Loopback.serverSocket();
        private final CountDownLatch closed = new CountDownLatch(1);

        StallingServer(Duration stall) throws IOException {
            Thread.ofPlatform().daemon().start(() -> {
                try (Socket client = socket.accept()) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream(),
                            StandardCharsets.US_ASCII));
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) {
                    }
                    OutputStream out = client.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 10000\r\n\r\n"
                            + "<html>").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    closed.await(stall.toMillis(), TimeUnit.MILLISECONDS);
                } catch (IOException | InterruptedException e) {
                }
            });
        }

        int port() {
            return socket.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            closed.countDown();
            socket.close();
        }
    }

    @Test
    @DisplayName("shutdown: a fetch waiting to retry stops when its thread is interrupted and sends no further request")
    void interruptDuringRetryBackoffStopsTheFetch() throws Exception {
        site.stubFor(get("/down").willReturn(aResponse().withStatus(503)));
        HttpFetcher patient = fetcher(settings(Duration.ofSeconds(5), 1_000_000, 3, Duration.ofSeconds(60), Duration.ZERO));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicBoolean interruptFlagKept = new AtomicBoolean();
        Thread worker = Thread.ofPlatform().start(() -> {
            try {
                patient.get(url("/down"));
            } catch (RuntimeException e) {
                failure.set(e);
                interruptFlagKept.set(Thread.currentThread().isInterrupted());
            }
        });

        Awaitility.await().atMost(Duration.ofSeconds(10))
                .until(() -> site.findAll(getRequestedFor(urlEqualTo("/down"))).size() == 1);
        worker.interrupt();
        worker.join(Duration.ofSeconds(10));

        assertThat(worker.isAlive()).isFalse();
        assertThat(failure.get()).isNotNull();
        assertThat(interruptFlagKept).isTrue();
        site.verify(1, getRequestedFor(urlEqualTo("/down")));
    }

    @Test
    @DisplayName("requests to the same host are spaced by the minimum delay")
    void requestsToTheSameHostAreThrottled() {
        site.stubFor(get("/t").willReturn(ok("x")));
        HttpFetcher polite = new HttpFetcher(
                settings(Duration.ofSeconds(5), 1_000_000, 3, Duration.ofMillis(5), Duration.ZERO),
                fixturePolicy(), new HostThrottle(Duration.ofMillis(300)));
        long start = System.nanoTime();

        polite.get(url("/t"));
        polite.get(url("/t"));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(300));
        site.verify(2, getRequestedFor(urlEqualTo("/t")));
    }

    @Test
    void invalidSettingsAreRejected() {
        assertThatThrownBy(() -> new HttpFetcher.Settings(" ", Duration.ofSeconds(1), 1, 1, Duration.ZERO, Duration.ZERO, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpFetcher.Settings("ua", Duration.ZERO, 1, 1, Duration.ZERO, Duration.ZERO, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpFetcher.Settings("ua", Duration.ofSeconds(1), 0, 1, Duration.ZERO, Duration.ZERO, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpFetcher.Settings("ua", Duration.ofSeconds(1), 1, 0, Duration.ZERO, Duration.ZERO, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpFetcher.Settings("ua", Duration.ofSeconds(1), 1, 1, Duration.ofMillis(-1),
                Duration.ZERO, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpFetcher.Settings("ua", Duration.ofSeconds(1), 1, 1, Duration.ZERO, Duration.ZERO, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
