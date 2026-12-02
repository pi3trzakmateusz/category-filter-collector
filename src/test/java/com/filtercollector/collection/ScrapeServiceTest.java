package com.filtercollector.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.ScrapeTarget;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.RetailerAdapter;
import com.filtercollector.scraping.RetailerAdapters;
import com.filtercollector.scraping.ScrapeException;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.scraping.ScrapedCategory;
import com.filtercollector.support.Entities;
import com.filtercollector.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(OutputCaptureExtension.class)
class ScrapeServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-02T03:00:00.123456789Z");
    private static final Instant T0_MICROS = Instant.parse("2026-12-02T03:00:00.123456Z");
    private static final String MM_URL = "https://mediamarkt.pl/pl/category/ekspresy-cisnieniowe-25687.html";
    private static final String ME_URL = "https://www.mediaexpert.pl/agd-do-zabudowy/plyty-do-zabudowy";

    private final MutableClock clock = new MutableClock(T0);
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final SnapshotWriter writer = mock(SnapshotWriter.class);
    private final ScrapeLocks locks = new ScrapeLocks();
    private final FakeAdapter mediamarkt = new FakeAdapter("mediamarkt");
    private final FakeAdapter mediaexpert = new FakeAdapter("mediaexpert");
    private ScrapeService service;

    private static final List<ExtractedFilter> FILTERS = List.of(
            ExtractedFilter.list("Promocje i oferty MediaMarkt", null, List.of(new ExtractedAttribute("Cyber Week", 82))),
            ExtractedFilter.range("Cena", "zł", new BigDecimal("284"), new BigDecimal("10899")),
            ExtractedFilter.list("Marka", null, List.of(new ExtractedAttribute("PHILIPS", 40),
                    new ExtractedAttribute("DE LONGHI", null))));

    static final class FakeAdapter implements RetailerAdapter {
        private final String id;
        final List<URI> requested = new ArrayList<>();
        Function<URI, List<ExtractedFilter>> behaviour = uri -> List.of();
        UnaryOperator<URI> servedFrom = uri -> uri;

        FakeAdapter(String id) {
            this.id = id;
        }

        @Override
        public String retailerId() {
            return id;
        }

        @Override
        public ScrapedCategory scrape(URI categoryUrl) {
            requested.add(categoryUrl);
            return new ScrapedCategory(servedFrom.apply(categoryUrl), behaviour.apply(categoryUrl));
        }
    }

    @BeforeEach
    void setUp() {
        service = new ScrapeService(categories, new RetailerAdapters(List.of(mediamarkt, mediaexpert)), writer, locks, clock);
        when(categories.findScrapeTarget(1L)).thenReturn(Optional.of(new ScrapeTarget(1L, MM_URL, "mediamarkt.pl", "mediamarkt", true)));
        when(categories.findScrapeTarget(2L)).thenReturn(Optional.of(new ScrapeTarget(2L, ME_URL, "www.mediaexpert.pl", "mediaexpert", true)));
        when(categories.findScrapeTarget(3L)).thenReturn(Optional.of(new ScrapeTarget(3L, MM_URL + "x", "mediamarkt.pl", "mediamarkt", false)));
        when(writer.saveSuccess(anyLong(), any(), any(), any(), any())).thenAnswer(invocation ->
                Entities.success(invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3),
                        invocation.<List<?>>getArgument(4).size()));
        when(writer.saveFailure(anyLong(), any(), any(), any(), any(), any(), any())).thenAnswer(invocation ->
                Entities.failure(invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3),
                        invocation.getArgument(4), invocation.getArgument(5), invocation.getArgument(6)));
    }

    @Nested
    @DisplayName("Outcome recording")
    class Outcomes {

        @Test
        void successStoresTheAdapterFiltersInOrderWithStartAndFinishTimes() {
            mediamarkt.behaviour = uri -> {
                clock.advance(Duration.ofMillis(1_500));
                return FILTERS;
            };

            ScrapeEntity recorded = service.scrape(1L, TriggerType.MANUAL);

            verify(writer).saveSuccess(1L, TriggerType.MANUAL, T0_MICROS, T0_MICROS.plusMillis(1_500), FILTERS);
            verify(writer, never()).saveFailure(anyLong(), any(), any(), any(), any(), any(), any());
            assertThat(recorded.getOutcome()).isEqualTo(ScrapeOutcome.SUCCESS);
            assertThat(recorded.getFilterCount()).isEqualTo(3);
            assertThat(mediamarkt.requested).containsExactly(URI.create(MM_URL));
        }

        @Test
        @DisplayName("an empty filter list is a successful snapshot with 0 filters")
        void emptyFilterListIsStillASuccess() {
            ScrapeEntity recorded = service.scrape(1L, TriggerType.SCHEDULED);

            verify(writer).saveSuccess(1L, TriggerType.SCHEDULED, T0_MICROS, T0_MICROS, List.of());
            assertThat(recorded.getFilterCount()).isZero();
        }

        @Test
        void knownFailureIsRecordedWithItsOutcomeStatusAndMessage() {
            mediaexpert.behaviour = uri -> {
                clock.advance(Duration.ofMillis(80));
                throw new ScrapeException(ScrapeOutcome.BLOCKED,
                        "Anti-bot challenge detected (cf-mitigated: challenge); bypass is out of scope", 403, null);
            };

            ScrapeEntity recorded = service.scrape(2L, TriggerType.SCHEDULED);

            verify(writer).saveFailure(2L, TriggerType.SCHEDULED, T0_MICROS, T0_MICROS.plusMillis(80), ScrapeOutcome.BLOCKED,
                    403, "Anti-bot challenge detected (cf-mitigated: challenge); bypass is out of scope");
            verify(writer, never()).saveSuccess(anyLong(), any(), any(), any(), any());
            assertThat(recorded.getOutcome()).isEqualTo(ScrapeOutcome.BLOCKED);
            assertThat(recorded.getFilterCount()).isNull();
        }

        @Test
        void unexpectedExceptionIsAnInternalErrorWhoseMessageHidesTheDetails() {
            mediamarkt.behaviour = uri -> {
                throw new NullPointerException("password=hunter2 in internal state");
            };

            ScrapeEntity recorded = service.scrape(1L, TriggerType.MANUAL);

            ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
            verify(writer).saveFailure(eq(1L), eq(TriggerType.MANUAL), eq(T0_MICROS), eq(T0_MICROS),
                    eq(ScrapeOutcome.INTERNAL_ERROR), isNull(), message.capture());
            assertThat(message.getValue()).doesNotContain("hunter2");
            assertThat(recorded.getOutcome()).isEqualTo(ScrapeOutcome.INTERNAL_ERROR);
        }

        @Test
        @DisplayName("a snapshot write that fails is recorded as a failed attempt, not lost")
        void failedSnapshotWriteIsRecordedAsInternalError() {
            mediamarkt.behaviour = uri -> FILTERS;
            doThrow(new DataIntegrityViolationException("value too long for type character varying(1000)"))
                    .when(writer).saveSuccess(anyLong(), any(), any(), any(), any());

            ScrapeEntity recorded = service.scrape(1L, TriggerType.SCHEDULED);

            verify(writer).saveFailure(eq(1L), eq(TriggerType.SCHEDULED), any(), any(), eq(ScrapeOutcome.INTERNAL_ERROR),
                    isNull(), anyString());
            assertThat(recorded.getOutcome()).isEqualTo(ScrapeOutcome.INTERNAL_ERROR);
        }

        @Test
        void adapterIsChosenByTheRetailerOfTheCategoryHost() {
            service.scrape(2L, TriggerType.MANUAL);

            assertThat(mediaexpert.requested).containsExactly(URI.create(ME_URL));
            assertThat(mediamarkt.requested).isEmpty();
        }

        @Test
        void finishTimeNeverPrecedesStartTimeWhenTheWallClockStepsBack() {
            mediamarkt.behaviour = uri -> {
                clock.advance(Duration.ofSeconds(-5));
                return FILTERS;
            };

            service.scrape(1L, TriggerType.MANUAL);

            verify(writer).saveSuccess(1L, TriggerType.MANUAL, T0_MICROS, T0_MICROS, FILTERS);
        }

        @Test
        void longFailureMessageIsBoundedToTheColumnSize() {
            mediamarkt.behaviour = uri -> {
                throw ScrapeException.unrecognisedStructure("facet 3 (" + "Ż".repeat(5_000) + ") has unknown filterStyle X");
            };

            service.scrape(1L, TriggerType.MANUAL);

            ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
            verify(writer).saveFailure(anyLong(), any(), any(), any(), eq(ScrapeOutcome.UNRECOGNISED_STRUCTURE), isNull(),
                    message.capture());
            assertThat(message.getValue().codePointCount(0, message.getValue().length())).isLessThanOrEqualTo(1_000);
        }
    }

    @Nested
    @DisplayName("Per-category lock")
    class Locking {

        @Test
        void categoryAlreadyBeingScrapedIsRejectedWithoutCallingTheAdapter() {
            assertThat(locks.tryAcquire(1L)).isTrue();

            assertThatThrownBy(() -> service.scrape(1L, TriggerType.MANUAL))
                    .isInstanceOfSatisfying(ScrapeInProgressException.class, e -> assertThat(e.categoryId()).isEqualTo(1L));
            assertThat(mediamarkt.requested).isEmpty();
            verifyNoInteractions(writer);
        }

        @Test
        void lockOfOneCategoryDoesNotBlockAnother() {
            assertThat(locks.tryAcquire(1L)).isTrue();

            assertThat(service.scrape(2L, TriggerType.MANUAL).getOutcome()).isEqualTo(ScrapeOutcome.SUCCESS);
        }

        @Test
        void lockIsReleasedAfterSuccess() {
            service.scrape(1L, TriggerType.MANUAL);

            assertThat(locks.tryAcquire(1L)).isTrue();
        }

        @Test
        void lockIsReleasedAfterAKnownFailure() {
            mediamarkt.behaviour = uri -> {
                throw new ScrapeException(ScrapeOutcome.NETWORK_ERROR, "timeout");
            };

            service.scrape(1L, TriggerType.MANUAL);

            assertThat(locks.tryAcquire(1L)).isTrue();
        }

        @Test
        void lockIsReleasedWhenEvenRecordingTheFailureThrows() {
            mediamarkt.behaviour = uri -> {
                throw new IllegalStateException("boom");
            };
            doThrow(new IllegalStateException("database down"))
                    .when(writer).saveFailure(anyLong(), any(), any(), any(), any(), any(), any());

            assertThatThrownBy(() -> service.scrape(1L, TriggerType.MANUAL)).hasMessage("database down");
            assertThat(locks.tryAcquire(1L)).isTrue();
        }

        @Test
        void unknownCategoryIsRejectedAndTheLockReleased() {
            when(categories.findScrapeTarget(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.scrape(99L, TriggerType.MANUAL)).isInstanceOf(IllegalArgumentException.class);
            assertThat(locks.tryAcquire(99L)).isTrue();
            verifyNoInteractions(writer);
        }

        @Test
        void inactiveCategoryIsNotScrapedAndTheLockReleased() {
            assertThatThrownBy(() -> service.scrape(3L, TriggerType.SCHEDULED)).isInstanceOf(IllegalStateException.class);
            assertThat(mediamarkt.requested).isEmpty();
            assertThat(locks.tryAcquire(3L)).isTrue();
            verifyNoInteractions(writer);
        }
    }

    @Nested
    @DisplayName("One log line per attempt")
    class AttemptLog {

        @Test
        void successLineNamesCategoryOutcomeFilterCountAndDuration(CapturedOutput output) {
            mediamarkt.behaviour = uri -> FILTERS;

            service.scrape(1L, TriggerType.SCHEDULED);

            assertThat(output.getAll()).containsPattern(
                    "categoryId=1 host=mediamarkt\\.pl trigger=SCHEDULED outcome=SUCCESS filters=3 durationMs=\\d+")
                    .doesNotContain("finalUrl=");
        }

        @Test
        @DisplayName("a category served from another URL (redirect) names that final URL in its success line")
        void successLineNamesTheFinalUrlWhenThePageWasRedirected(CapturedOutput output) {
            URI moved = URI.create("https://mediamarkt.pl/pl/category/ekspresy-do-kawy-25687.html");
            mediamarkt.behaviour = uri -> FILTERS;
            mediamarkt.servedFrom = uri -> moved;

            service.scrape(1L, TriggerType.MANUAL);

            assertThat(output.getAll()).containsPattern("categoryId=1 host=mediamarkt\\.pl trigger=MANUAL outcome=SUCCESS "
                    + "filters=3 durationMs=\\d+ scrapeId=\\S+ finalUrl=" + Pattern.quote(moved.toString()) + "\\R");
        }

        @Test
        void failureLineNamesOutcomeHttpStatusAndDuration(CapturedOutput output) {
            mediaexpert.behaviour = uri -> {
                throw new ScrapeException(ScrapeOutcome.BLOCKED, "Anti-bot challenge detected", 403, null);
            };

            service.scrape(2L, TriggerType.MANUAL);

            assertThat(output.getAll()).containsPattern(
                    "categoryId=2 host=www\\.mediaexpert\\.pl trigger=MANUAL outcome=BLOCKED httpStatus=403 durationMs=\\d+");
        }
    }

    @Nested
    @DisplayName("Stored failure messages are bounded and single-line")
    class BoundedMessage {

        @Test
        void nullStaysNull() {
            assertThat(ScrapeService.boundedMessage(null)).isNull();
        }

        @Test
        void controlCharactersAreReplacedSoTheyCannotForgeLogLines() {
            assertThat(ScrapeService.boundedMessage("facet\nINFO fake line\r\u0000x")).isEqualTo("facet INFO fake line  x");
        }

        @Test
        void messageAtTheLimitIsKept() {
            String message = "Ł".repeat(1_000);

            assertThat(ScrapeService.boundedMessage(message)).isEqualTo(message);
        }

        @Test
        void longerMessageIsCutToTheLimitWithAnEllipsis() {
            String bounded = ScrapeService.boundedMessage("a".repeat(1_001));

            assertThat(bounded).hasSize(1_000).endsWith("…");
        }

        @Test
        void surrogatePairsAreNotSplit() {
            String bounded = ScrapeService.boundedMessage("\uD83D\uDD25".repeat(1_200));

            assertThat(bounded.codePointCount(0, bounded.length())).isEqualTo(1_000);
            assertThat(bounded).endsWith("…").doesNotContain("\uFFFD");
            assertThat(Character.isHighSurrogate(bounded.charAt(bounded.length() - 2))).isFalse();
        }
    }
}
