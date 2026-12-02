package com.filtercollector.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.filtercollector.config.ScraperProperties;
import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.ScrapeRepository;
import com.filtercollector.persistence.ScrapeTarget;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.RetailerAdapter;
import com.filtercollector.scraping.RetailerAdapters;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.scraping.ScrapedCategory;
import com.filtercollector.support.Entities;
import com.filtercollector.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

@DisplayName("Overlapping runs of one category never execute concurrently")
class ScrapeOverlapTest {

    private static final URI SLOW = URI.create("https://mediamarkt.pl/pl/category/slow.html");
    private static final URI FAST = URI.create("https://mediamarkt.pl/pl/category/fast.html");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-02T03:00:00Z"));
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final ScrapeRepository scrapes = mock(ScrapeRepository.class);
    private final SnapshotWriter writer = mock(SnapshotWriter.class);
    private final Map<Long, Instant> latestSnapshotAt = new ConcurrentHashMap<>();
    private final BlockingAdapter adapter = new BlockingAdapter();
    private final ExecutorService background = Executors.newSingleThreadExecutor();
    private ScrapeService service;
    private ScrapeScheduler scheduler;

    static final class BlockingAdapter implements RetailerAdapter {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final Map<URI, AtomicInteger> calls = new ConcurrentHashMap<>();
        final Map<URI, AtomicInteger> running = new ConcurrentHashMap<>();
        final Map<URI, AtomicInteger> maxRunning = new ConcurrentHashMap<>();

        @Override
        public String retailerId() {
            return "mediamarkt";
        }

        @Override
        public ScrapedCategory scrape(URI url) {
            calls.computeIfAbsent(url, u -> new AtomicInteger()).incrementAndGet();
            int now = running.computeIfAbsent(url, u -> new AtomicInteger()).incrementAndGet();
            maxRunning.computeIfAbsent(url, u -> new AtomicInteger()).accumulateAndGet(now, Math::max);
            try {
                if (url.equals(SLOW) && release.getCount() > 0) {
                    entered.countDown();
                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("test never released the adapter");
                    }
                }
                return new ScrapedCategory(url,
                        List.of(ExtractedFilter.list("Marka", null, List.of(new ExtractedAttribute("PHILIPS", 40)))));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } finally {
                running.get(url).decrementAndGet();
            }
        }

        int callsFor(URI url) {
            AtomicInteger count = calls.get(url);
            return count == null ? 0 : count.get();
        }

        int maxConcurrencyFor(URI url) {
            AtomicInteger max = maxRunning.get(url);
            return max == null ? 0 : max.get();
        }
    }

    @BeforeEach
    void setUp() {
        when(categories.findActiveIds()).thenReturn(List.of(1L, 2L));
        when(categories.findScrapeTarget(1L)).thenReturn(Optional.of(new ScrapeTarget(1L, SLOW.toString(), "mediamarkt.pl", "mediamarkt", true)));
        when(categories.findScrapeTarget(2L)).thenReturn(Optional.of(new ScrapeTarget(2L, FAST.toString(), "mediamarkt.pl", "mediamarkt", true)));
        when(scrapes.existsByCategoryIdAndOutcomeAndFinishedAtGreaterThanEqual(anyLong(), any(), any()))
                .thenAnswer(invocation -> {
                    Instant latest = latestSnapshotAt.get(invocation.<Long>getArgument(0));
                    return latest != null && !latest.isBefore(invocation.getArgument(2));
                });
        when(writer.saveSuccess(anyLong(), any(), any(), any(), any())).thenAnswer(invocation -> {
            latestSnapshotAt.put(invocation.getArgument(0), invocation.getArgument(3));
            return Entities.success(invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3),
                    invocation.<List<?>>getArgument(4).size());
        });
        when(writer.saveFailure(anyLong(), any(), any(), any(), any(), any(), any())).thenAnswer(invocation ->
                Entities.failure(invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3),
                        invocation.getArgument(4), invocation.getArgument(5), invocation.getArgument(6)));
        service = new ScrapeService(categories, new RetailerAdapters(List.of(adapter)), writer, new ScrapeLocks(), clock);
        ScraperProperties properties = new ScraperProperties(
                new ScraperProperties.Schedule("0 0 4 * * *", ZoneId.of("Europe/Warsaw")),
                new ScraperProperties.Http("ua", Duration.ofSeconds(20), DataSize.ofMegabytes(10), 3, Duration.ofSeconds(2),
                        Duration.ofSeconds(30), 5, Duration.ofSeconds(2)),
                List.of(new ScraperProperties.HostEntry("mediamarkt.pl", "mediamarkt", false, List.of(SLOW.toString()))));
        scheduler = new ScrapeScheduler(categories, scrapes, service, clock, properties);
    }

    @AfterEach
    void tearDown() {
        adapter.release.countDown();
        background.shutdownNow();
    }

    private void awaitAdapterEntered() throws InterruptedException {
        assertThat(adapter.entered.await(10, TimeUnit.SECONDS)).as("first run reached the adapter").isTrue();
    }

    @Test
    void manualTriggerWhileAManualRunIsActiveIsRejected() throws Exception {
        Future<ScrapeEntity> first = background.submit(() -> service.scrape(1L, TriggerType.MANUAL));
        awaitAdapterEntered();

        assertThatThrownBy(() -> service.scrape(1L, TriggerType.MANUAL)).isInstanceOf(ScrapeInProgressException.class);

        adapter.release.countDown();
        assertThat(first.get(10, TimeUnit.SECONDS).getOutcome()).isEqualTo(ScrapeOutcome.SUCCESS);
        assertThat(service.scrape(1L, TriggerType.MANUAL).getOutcome()).isEqualTo(ScrapeOutcome.SUCCESS);
        assertThat(adapter.callsFor(SLOW)).isEqualTo(2);
        assertThat(adapter.maxConcurrencyFor(SLOW)).isEqualTo(1);
    }

    @Test
    void scheduledRunSkipsTheCategoryAManualRunHoldsAndContinuesWithTheOthers() throws Exception {
        Future<ScrapeEntity> manual = background.submit(() -> service.scrape(1L, TriggerType.MANUAL));
        awaitAdapterEntered();

        scheduler.runDaily();

        assertThat(adapter.callsFor(SLOW)).isEqualTo(1);
        assertThat(adapter.callsFor(FAST)).isEqualTo(1);
        adapter.release.countDown();
        assertThat(manual.get(10, TimeUnit.SECONDS).getOutcome()).isEqualTo(ScrapeOutcome.SUCCESS);
        assertThat(adapter.maxConcurrencyFor(SLOW)).isEqualTo(1);
    }

    @Test
    void twoOverlappingScheduledRunsScrapeEachCategoryOnce() throws Exception {
        Future<?> firstRun = background.submit(scheduler::runDaily);
        awaitAdapterEntered();

        scheduler.runDaily();
        adapter.release.countDown();
        firstRun.get(10, TimeUnit.SECONDS);

        assertThat(adapter.callsFor(SLOW)).isEqualTo(1);
        assertThat(adapter.callsFor(FAST)).isEqualTo(1);
        assertThat(adapter.maxConcurrencyFor(SLOW)).isEqualTo(1);
        assertThat(latestSnapshotAt).containsOnlyKeys(1L, 2L);
    }
}
