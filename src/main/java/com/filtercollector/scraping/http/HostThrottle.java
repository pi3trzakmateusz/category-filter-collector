package com.filtercollector.scraping.http;

import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class HostThrottle {

    private final long minDelayNanos;
    private final Map<String, Long> nextStartByHost = new HashMap<>();

    public HostThrottle(Duration minDelay) {
        if (minDelay.isNegative()) {
            throw new IllegalArgumentException("Minimum delay per host must not be negative: " + minDelay);
        }
        this.minDelayNanos = minDelay.toNanos();
    }

    public void awaitTurn(String host) throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Interrupted before the request to " + host);
        }
        String key = host.toLowerCase(Locale.ROOT);
        long start = reserveStart(key);
        long waitNanos = start - System.nanoTime();
        if (waitNanos > 0) {
            try {
                TimeUnit.NANOSECONDS.sleep(waitNanos);
            } catch (InterruptedException e) {
                release(key, start);
                throw e;
            }
        }
    }

    private synchronized long reserveStart(String host) {
        long now = System.nanoTime();
        Long reserved = nextStartByHost.get(host);
        long start = reserved == null || reserved - now <= 0 ? now : reserved;
        nextStartByHost.put(host, start + minDelayNanos);
        return start;
    }

    private synchronized void release(String host, long start) {
        nextStartByHost.replace(host, start + minDelayNanos, start);
    }
}
