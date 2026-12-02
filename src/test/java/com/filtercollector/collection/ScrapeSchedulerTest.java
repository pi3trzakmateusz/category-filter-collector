package com.filtercollector.collection;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.filtercollector.config.ScraperProperties;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.ScrapeRepository;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.util.unit.DataSize;

class ScrapeSchedulerTest {

    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final ScrapeRepository scrapes = mock(ScrapeRepository.class);
    private final ScrapeService scrapeService = mock(ScrapeService.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T23:30:00Z"));
    private final Map<Long, Instant> latestSnapshotAt = new HashMap<>();

    @BeforeEach
    void simulateSnapshotStore() {
        when(scrapes.existsByCategoryIdAndOutcomeAndFinishedAtGreaterThanEqual(anyLong(), any(), any()))
                .thenAnswer(invocation -> {
                    Instant latest = latestSnapshotAt.get(invocation.<Long>getArgument(0));
                    return invocation.getArgument(1) == ScrapeOutcome.SUCCESS
                            && latest != null && !latest.isBefore(invocation.getArgument(2));
                });
    }

    private ScrapeScheduler scheduler(String zone) {
        ScraperProperties properties = new ScraperProperties(
                new ScraperProperties.Schedule("0 0 4 * * *", ZoneId.of(zone)),
                new ScraperProperties.Http("ua", Duration.ofSeconds(20), DataSize.ofMegabytes(10), 3, Duration.ofSeconds(2),
                        Duration.ofSeconds(30), 5, Duration.ofSeconds(2)),
                List.of(new ScraperProperties.HostEntry("mediamarkt.pl", "mediamarkt", false,
                        List.of("https://mediamarkt.pl/pl/category/x.html"))));
        return new ScrapeScheduler(categories, scrapes, scrapeService, clock, properties);
    }

    @Test
    void everyActiveCategoryWithoutASnapshotTodayIsScrapedInTheOrderTheRepositoryReturns() {
        when(categories.findActiveIds()).thenReturn(List.of(1L, 2L, 5L));

        scheduler("Europe/Warsaw").runDaily();

        InOrder order = inOrder(scrapeService);
        order.verify(scrapeService).scrape(1L, TriggerType.SCHEDULED);
        order.verify(scrapeService).scrape(2L, TriggerType.SCHEDULED);
        order.verify(scrapeService).scrape(5L, TriggerType.SCHEDULED);
    }

    @Test
    void noActiveCategoriesMeansNoScrapes() {
        when(categories.findActiveIds()).thenReturn(List.of());

        scheduler("Europe/Warsaw").runDaily();

        verifyNoInteractions(scrapeService);
    }

    @Nested
    @DisplayName("A category with a snapshot from today (in the schedule zone) is skipped")
    class SameDaySkip {

        @Test
        @DisplayName("00:30 in Warsaw: a snapshot from 23:50 Warsaw time is yesterday's, one from 00:05 is today's")
        void dayBoundaryFollowsTheScheduleZone() {
            when(categories.findActiveIds()).thenReturn(List.of(1L, 2L));
            latestSnapshotAt.put(1L, Instant.parse("2026-12-01T22:50:00Z"));
            latestSnapshotAt.put(2L, Instant.parse("2026-12-01T23:05:00Z"));

            scheduler("Europe/Warsaw").runDaily();

            verify(scrapeService).scrape(1L, TriggerType.SCHEDULED);
            verify(scrapeService, never()).scrape(eq(2L), any());
        }

        @Test
        @DisplayName("the same instants in a UTC schedule are both from today")
        void utcScheduleUsesTheUtcDay() {
            when(categories.findActiveIds()).thenReturn(List.of(1L, 2L));
            latestSnapshotAt.put(1L, Instant.parse("2026-12-01T22:50:00Z"));
            latestSnapshotAt.put(2L, Instant.parse("2026-12-01T23:05:00Z"));

            scheduler("UTC").runDaily();

            verifyNoInteractions(scrapeService);
        }

        @Test
        @DisplayName("summer time: local midnight is 22:00 UTC and a snapshot exactly at midnight counts as today")
        void startOfDayIsInclusiveAndDaylightSavingAware() {
            clock.set(Instant.parse("2026-07-15T22:30:00Z"));
            when(categories.findActiveIds()).thenReturn(List.of(1L, 2L));
            latestSnapshotAt.put(1L, Instant.parse("2026-07-15T21:59:59.999999Z"));
            latestSnapshotAt.put(2L, Instant.parse("2026-07-15T22:00:00Z"));

            scheduler("Europe/Warsaw").runDaily();

            verify(scrapeService).scrape(1L, TriggerType.SCHEDULED);
            verify(scrapeService, never()).scrape(eq(2L), any());
        }

        @Test
        void aSecondFiringOnTheSameDayOnlyRetriesCategoriesWithoutASnapshot() {
            when(categories.findActiveIds()).thenReturn(List.of(1L, 2L));
            ScrapeScheduler scheduler = scheduler("Europe/Warsaw");
            when(scrapeService.scrape(1L, TriggerType.SCHEDULED)).thenAnswer(invocation -> {
                latestSnapshotAt.put(1L, clock.instant());
                return null;
            });

            scheduler.runDaily();
            clock.advance(Duration.ofHours(6));
            scheduler.runDaily();

            verify(scrapeService).scrape(1L, TriggerType.SCHEDULED);
            verify(scrapeService, times(2)).scrape(2L, TriggerType.SCHEDULED);
        }

        @Test
        void aSnapshotFromYesterdayDoesNotPreventTodaysRun() {
            when(categories.findActiveIds()).thenReturn(List.of(1L));
            latestSnapshotAt.put(1L, Instant.parse("2026-11-30T03:00:00Z"));

            scheduler("Europe/Warsaw").runDaily();

            verify(scrapeService).scrape(1L, TriggerType.SCHEDULED);
        }
    }

    @Nested
    @DisplayName("One failing category does not stop the others")
    class FailureIsolation {

        @Test
        void exceptionInOneCategoryDoesNotStopTheNextOnes() {
            when(categories.findActiveIds()).thenReturn(List.of(1L, 2L, 3L));
            when(scrapeService.scrape(1L, TriggerType.SCHEDULED)).thenThrow(new IllegalStateException("adapter bug"));
            when(scrapeService.scrape(2L, TriggerType.SCHEDULED)).thenThrow(new ScrapeInProgressException(2L));

            scheduler("Europe/Warsaw").runDaily();

            InOrder order = inOrder(scrapeService);
            order.verify(scrapeService).scrape(1L, TriggerType.SCHEDULED);
            order.verify(scrapeService).scrape(2L, TriggerType.SCHEDULED);
            order.verify(scrapeService).scrape(3L, TriggerType.SCHEDULED);
        }

        @Test
        void failingSnapshotLookupForOneCategoryDoesNotStopTheOthers() {
            when(categories.findActiveIds()).thenReturn(List.of(1L, 2L));
            when(scrapes.existsByCategoryIdAndOutcomeAndFinishedAtGreaterThanEqual(eq(1L), any(), any()))
                    .thenThrow(new IllegalStateException("query failed"));

            scheduler("Europe/Warsaw").runDaily();

            verify(scrapeService, never()).scrape(eq(1L), any());
            verify(scrapeService).scrape(2L, TriggerType.SCHEDULED);
        }
    }
}
