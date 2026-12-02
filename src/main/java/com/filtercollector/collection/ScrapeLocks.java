package com.filtercollector.collection;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

@Component
public class ScrapeLocks {

    private final Set<Long> running = ConcurrentHashMap.newKeySet();

    public boolean tryAcquire(long categoryId) {
        return running.add(categoryId);
    }

    public void release(long categoryId) {
        running.remove(categoryId);
    }
}
