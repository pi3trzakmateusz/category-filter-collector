package com.filtercollector.scraping.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Per-host politeness delay")
class HostThrottleTest {

    @Test
    void secondRequestToTheSameHostWaitsForTheMinimumDelay() throws InterruptedException {
        HostThrottle throttle = new HostThrottle(Duration.ofMillis(250));
        long start = System.nanoTime();

        throttle.awaitTurn("mediamarkt.pl");
        throttle.awaitTurn("MEDIAMARKT.pl");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(250));
    }

    @Test
    void otherHostsDoNotWaitForEachOther() throws InterruptedException {
        HostThrottle throttle = new HostThrottle(Duration.ofSeconds(5));
        long start = System.nanoTime();

        throttle.awaitTurn("mediamarkt.pl");
        throttle.awaitTurn("www.mediaexpert.pl");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void zeroDelayNeverWaits() throws InterruptedException {
        HostThrottle throttle = new HostThrottle(Duration.ZERO);
        long start = System.nanoTime();

        for (int i = 0; i < 100; i++) {
            throttle.awaitTurn("mediamarkt.pl");
        }

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void concurrentCallersAreSpacedOneAfterAnother() throws Exception {
        HostThrottle throttle = new HostThrottle(Duration.ofMillis(150));
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch go = new CountDownLatch(1);
        List<Long> starts = Collections.synchronizedList(new ArrayList<>());
        long released;
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                futures.add(pool.submit(() -> {
                    go.await();
                    throttle.awaitTurn("mediamarkt.pl");
                    starts.add(System.nanoTime());
                    return null;
                }));
            }
            released = System.nanoTime();
            go.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        long lastStart = starts.stream().mapToLong(Long::longValue).max().orElseThrow();
        assertThat(Duration.ofNanos(lastStart - released)).isGreaterThanOrEqualTo(Duration.ofMillis(300));
    }

    @Test
    @DisplayName("shutdown: an interrupted caller gets no slot, even when it would not have to wait")
    void interruptedCallerIsRefusedEvenWithoutAWait() {
        HostThrottle throttle = new HostThrottle(Duration.ZERO);
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> throttle.awaitTurn("mediamarkt.pl")).isInstanceOf(InterruptedException.class);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("an interrupted wait gives its slot back, so the next caller is not pushed back by it")
    void interruptedWaitGivesItsSlotBack() throws Exception {
        Duration delay = Duration.ofSeconds(1);
        HostThrottle throttle = new HostThrottle(delay);
        long start = System.nanoTime();
        throttle.awaitTurn("mediamarkt.pl");
        AtomicReference<Throwable> abandoned = new AtomicReference<>();
        Thread waiter = Thread.ofPlatform().start(() -> {
            try {
                throttle.awaitTurn("mediamarkt.pl");
            } catch (InterruptedException e) {
                abandoned.set(e);
            }
        });
        Awaitility.await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(Duration.ofSeconds(5))
                .until(() -> waiter.getState() == Thread.State.TIMED_WAITING);
        waiter.interrupt();
        waiter.join(Duration.ofSeconds(5));
        assertThat(abandoned.get()).as("the second caller was interrupted while waiting")
                .isInstanceOf(InterruptedException.class);

        throttle.awaitTurn("mediamarkt.pl");

        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .as("the third caller takes the abandoned slot one delay after the first, not two")
                .isGreaterThanOrEqualTo(delay)
                .isLessThan(delay.multipliedBy(2));
    }

    @Test
    @DisplayName("an interrupted waiter that is not the latest reservation leaves its gap, so later callers keep their spacing")
    void interruptedWaiterBehindALaterReservationKeepsItsGap() throws Exception {
        Duration delay = Duration.ofSeconds(1);
        HostThrottle throttle = new HostThrottle(delay);
        long start = System.nanoTime();
        throttle.awaitTurn("mediamarkt.pl");
        AtomicReference<Throwable> abandoned = new AtomicReference<>();
        Thread second = startWaiter(() -> {
            try {
                throttle.awaitTurn("mediamarkt.pl");
            } catch (InterruptedException e) {
                abandoned.set(e);
            }
        });
        AtomicLong thirdStartedAt = new AtomicLong();
        AtomicReference<Throwable> thirdFailure = new AtomicReference<>();
        Thread third = startWaiter(() -> {
            try {
                throttle.awaitTurn("mediamarkt.pl");
                thirdStartedAt.set(System.nanoTime());
            } catch (InterruptedException e) {
                thirdFailure.set(e);
            }
        });

        second.interrupt();
        second.join(Duration.ofSeconds(5));
        assertThat(abandoned.get()).as("the second caller was interrupted while waiting for the slot one delay after the first")
                .isInstanceOf(InterruptedException.class);

        throttle.awaitTurn("mediamarkt.pl");
        long fourthStartedAt = System.nanoTime();
        third.join(Duration.ofSeconds(10));

        assertThat(third.isAlive()).isFalse();
        assertThat(thirdFailure.get()).isNull();
        assertThat(Duration.ofNanos(thirdStartedAt.get() - start))
                .as("the third caller keeps its slot two delays after the first and is not pulled into the gap")
                .isGreaterThanOrEqualTo(delay.multipliedBy(2));
        assertThat(Duration.ofNanos(fourthStartedAt - start))
                .as("the fourth caller queues one delay behind the third, not in the abandoned gap or on the third's slot")
                .isGreaterThanOrEqualTo(delay.multipliedBy(3));
    }

    private static Thread startWaiter(Runnable waiter) {
        Thread thread = Thread.ofPlatform().start(waiter);
        Awaitility.await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(Duration.ofSeconds(5))
                .until(() -> thread.getState() == Thread.State.TIMED_WAITING);
        return thread;
    }

    @Test
    void negativeDelayIsRejected() {
        assertThatThrownBy(() -> new HostThrottle(Duration.ofMillis(-1))).isInstanceOf(IllegalArgumentException.class);
    }
}
