package com.filtercollector.scraping.http;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class HttpFetcher {

    private static final Logger log = LoggerFactory.getLogger(HttpFetcher.class);

    private static final String ACCEPT = "text/html,application/json;q=0.9,*/*;q=0.8";
    private static final Set<Integer> REDIRECT_STATUSES = Set.of(301, 302, 303, 307, 308);
    private static final Set<Integer> CHALLENGE_STATUSES = Set.of(403, 429, 503);
    private static final String CHALLENGE_BODY_MARKER = "cf_chl_opt";

    public record Settings(String userAgent, Duration timeout, int maxBodySize, int maxAttempts,
                           Duration initialBackoff, Duration maxRetryAfter, int maxRedirects) {

        public Settings {
            if (userAgent == null || userAgent.isBlank()) {
                throw new IllegalArgumentException("User-Agent must not be blank");
            }
            if (timeout == null || timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("Timeout must be positive: " + timeout);
            }
            if (maxBodySize < 1) {
                throw new IllegalArgumentException("Maximum body size must be positive: " + maxBodySize);
            }
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("Maximum attempts must be at least 1: " + maxAttempts);
            }
            if (initialBackoff == null || initialBackoff.isNegative()) {
                throw new IllegalArgumentException("Initial backoff must not be negative: " + initialBackoff);
            }
            if (maxRetryAfter == null || maxRetryAfter.isNegative()) {
                throw new IllegalArgumentException("Maximum Retry-After must not be negative: " + maxRetryAfter);
            }
            if (maxRedirects < 0) {
                throw new IllegalArgumentException("Maximum redirects must not be negative: " + maxRedirects);
            }
        }
    }

    private final Settings settings;
    private final OutboundPolicy policy;
    private final HostThrottle throttle;

    public HttpFetcher(Settings settings, OutboundPolicy policy, HostThrottle throttle) {
        this.settings = settings;
        this.policy = policy;
        this.throttle = throttle;
    }

    public FetchedPage get(URI uri) {
        for (int attempt = 1; ; attempt++) {
            try {
                return fetchFollowingRedirects(uri);
            } catch (TransientFailure failure) {
                if (attempt >= settings.maxAttempts()) {
                    throw new ScrapeException(failure.outcome,
                            failure.getMessage() + " (after " + attempt + " attempts)", failure.httpStatus, failure.getCause());
                }
                Duration delay = retryDelay(attempt, failure.retryAfter);
                log.warn("Transient failure fetching {} (attempt {}/{}): {}; retrying in {} ms",
                        uri, attempt, settings.maxAttempts(), failure.getMessage(), delay.toMillis());
                pause(delay);
            }
        }
    }

    private FetchedPage fetchFollowingRedirects(URI origin) throws TransientFailure {
        checkPolicy(origin, origin, null);
        URI current = origin;
        for (int redirects = 0; ; redirects++) {
            awaitTurn(current.getHost());
            Connection.Response response = executeWithinDeadline(current);
            int status = response.statusCode();
            if (!REDIRECT_STATUSES.contains(status)) {
                return toPage(current, response);
            }
            if (redirects >= settings.maxRedirects()) {
                throw new ScrapeException(ScrapeOutcome.REDIRECT_REJECTED,
                        "More than %d redirects starting at %s".formatted(settings.maxRedirects(), origin), status, null);
            }
            URI next = redirectTarget(current, response);
            checkPolicy(next, origin, status);
            log.info("Following HTTP {} redirect from {} to {}", status, current, next);
            current = next;
        }
    }

    private void checkPolicy(URI target, URI origin, Integer redirectStatus) throws TransientFailure {
        try {
            policy.check(target, origin.getHost());
        } catch (UnknownHostException e) {
            throw new TransientFailure(ScrapeOutcome.NETWORK_ERROR, "Cannot resolve host of " + target, null, null, e);
        } catch (OutboundPolicy.TargetRejectedException e) {
            if (redirectStatus != null) {
                throw new ScrapeException(ScrapeOutcome.REDIRECT_REJECTED,
                        "Redirect from %s to %s rejected: %s".formatted(origin, target, e.getMessage()), redirectStatus, null);
            }
            throw new ScrapeException(ScrapeOutcome.NETWORK_ERROR,
                    "Outbound policy refused " + target + ": " + e.getMessage());
        }
    }

    private Connection.Response executeWithinDeadline(URI target) throws TransientFailure {
        FutureTask<Connection.Response> request = new FutureTask<>(() -> execute(target));
        Thread.ofVirtual().name("http-request").start(request);
        try {
            return request.get(settings.timeout().toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            request.cancel(true);
            throw new TransientFailure(ScrapeOutcome.NETWORK_ERROR,
                    "Request to %s exceeded the %d ms deadline".formatted(target, settings.timeout().toMillis()),
                    null, null, e);
        } catch (InterruptedException e) {
            request.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while requesting " + target, e);
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case TransientFailure failure -> throw failure;
                case RuntimeException failure -> throw failure;
                case Error error -> throw error;
                default -> throw new IllegalStateException("Unexpected failure requesting " + target, e.getCause());
            }
        }
    }

    private Connection.Response execute(URI target) throws TransientFailure {
        long startNanos = System.nanoTime();
        try {
            Connection.Response response = Jsoup.connect(target.toString())
                    .method(Connection.Method.GET)
                    .followRedirects(false)
                    .ignoreHttpErrors(true)
                    .ignoreContentType(true)
                    .maxBodySize(settings.maxBodySize())
                    .timeout(Math.toIntExact(settings.timeout().toMillis()))
                    .userAgent(settings.userAgent())
                    .header("Accept", ACCEPT)
                    .execute();
            response.readFully();
            log.debug("GET {} -> {} in {} ms", target, response.statusCode(), elapsedMillis(startNanos));
            return response;
        } catch (IOException | UncheckedIOException e) {
            Throwable cause = e instanceof UncheckedIOException unchecked ? unchecked.getCause() : e;
            throw new TransientFailure(ScrapeOutcome.NETWORK_ERROR,
                    "Request to %s failed: %s".formatted(target, describe(cause)), null, null, e);
        }
    }

    private FetchedPage toPage(URI finalUri, Connection.Response response) throws TransientFailure {
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            if (response.isTruncated()) {
                throw new ScrapeException(ScrapeOutcome.RESPONSE_TOO_LARGE,
                        "Response body of %s exceeds %d bytes".formatted(finalUri, settings.maxBodySize()), status, null);
            }
            return new FetchedPage(finalUri, status, response.body());
        }
        String challenge = challengeEvidence(status, response);
        if (challenge != null) {
            throw new ScrapeException(ScrapeOutcome.BLOCKED,
                    "Anti-bot challenge detected (" + challenge + "); bypass is out of scope", status, null);
        }
        if (status == 404 || status == 410) {
            throw new ScrapeException(ScrapeOutcome.NOT_FOUND, "HTTP %d for %s".formatted(status, finalUri), status, null);
        }
        String message = "HTTP %d for %s".formatted(status, finalUri);
        if (status == 429 || status >= 500) {
            throw new TransientFailure(ScrapeOutcome.HTTP_ERROR, message, status, retryAfter(response), null);
        }
        throw new ScrapeException(ScrapeOutcome.HTTP_ERROR, message, status, null);
    }

    private static String challengeEvidence(int status, Connection.Response response) {
        if (!CHALLENGE_STATUSES.contains(status)) {
            return null;
        }
        if ("challenge".equalsIgnoreCase(response.header("cf-mitigated"))) {
            return "cf-mitigated: challenge";
        }
        if (response.body().contains(CHALLENGE_BODY_MARKER)) {
            return CHALLENGE_BODY_MARKER + " in body";
        }
        return null;
    }

    private URI redirectTarget(URI current, Connection.Response response) {
        String location = response.header("Location");
        if (location == null || location.isBlank()) {
            throw new ScrapeException(ScrapeOutcome.REDIRECT_REJECTED,
                    "HTTP %d from %s without a Location header".formatted(response.statusCode(), current),
                    response.statusCode(), null);
        }
        try {
            URI resolved = current.resolve(new URI(location.strip()));
            return resolved.getRawFragment() == null ? resolved : withoutFragment(resolved);
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new ScrapeException(ScrapeOutcome.REDIRECT_REJECTED,
                    "Invalid redirect Location from " + current, response.statusCode(), e);
        }
    }

    private static URI withoutFragment(URI uri) throws URISyntaxException {
        String text = uri.toString();
        return new URI(text.substring(0, text.indexOf('#')));
    }

    private static Duration retryAfter(Connection.Response response) {
        String header = response.header("Retry-After");
        if (header == null || !header.strip().matches("\\d{1,9}")) {
            return null;
        }
        return Duration.ofSeconds(Long.parseLong(header.strip()));
    }

    private Duration retryDelay(int failedAttempt, Duration retryAfter) {
        Duration backoff = settings.initialBackoff().multipliedBy(1L << (failedAttempt - 1));
        if (retryAfter == null) {
            return backoff;
        }
        Duration requested = retryAfter.compareTo(settings.maxRetryAfter()) > 0 ? settings.maxRetryAfter() : retryAfter;
        return requested.compareTo(backoff) > 0 ? requested : backoff;
    }

    private void awaitTurn(String host) {
        try {
            throttle.awaitTurn(host);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the per-host request slot", e);
        }
    }

    private static void pause(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to retry", e);
        }
    }

    private static long elapsedMillis(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
    }

    private static String describe(Throwable error) {
        String name = error.getClass().getSimpleName();
        return error.getMessage() == null ? name : name + ": " + error.getMessage();
    }

    private static final class TransientFailure extends Exception {
        private final ScrapeOutcome outcome;
        private final Integer httpStatus;
        private final Duration retryAfter;

        TransientFailure(ScrapeOutcome outcome, String message, Integer httpStatus, Duration retryAfter, Throwable cause) {
            super(message, cause);
            this.outcome = outcome;
            this.httpStatus = httpStatus;
            this.retryAfter = retryAfter;
        }
    }
}
