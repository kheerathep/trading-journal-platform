package com.tradingjournal.platform.auth;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded in-memory sliding-window throttling for failed login attempts per key (email + IP).
 */
@Component
public class LoginThrottleService {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final Duration WINDOW = Duration.ofMinutes(15);
    static final int MAX_TRACKED_KEYS = 10_000;

    private final ConcurrentHashMap<String, Deque<Instant>> attemptsByKey = new ConcurrentHashMap<>();

    public boolean isBlocked(String key) {
        Deque<Instant> timestamps = attemptsByKey.get(key);
        if (timestamps == null) {
            return false;
        }
        synchronized (timestamps) {
            pruneExpired(timestamps, Instant.now());
            if (timestamps.isEmpty()) {
                attemptsByKey.remove(key, timestamps);
                return false;
            }
            return timestamps.size() >= MAX_FAILED_ATTEMPTS;
        }
    }

    public void recordFailure(String key) {
        Instant now = Instant.now();
        if (!attemptsByKey.containsKey(key) && attemptsByKey.size() >= MAX_TRACKED_KEYS) {
            evictExpiredOrOldest(now);
        }

        Deque<Instant> timestamps = attemptsByKey.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            pruneExpired(timestamps, now);
            timestamps.addLast(now);
        }
    }

    public void reset(String key) {
        attemptsByKey.remove(key);
    }

    public void clearAll() {
        attemptsByKey.clear();
    }

    int trackedKeyCount() {
        return attemptsByKey.size();
    }

    private void evictExpiredOrOldest(Instant now) {
        Iterator<Map.Entry<String, Deque<Instant>>> it = attemptsByKey.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Deque<Instant>> entry = it.next();
            Deque<Instant> q = entry.getValue();
            synchronized (q) {
                pruneExpired(q, now);
                if (q.isEmpty()) {
                    it.remove();
                }
            }
        }
        // If still at/above cap after pruning stale entries, shed oldest tracked entries to bound memory
        int excess = attemptsByKey.size() - MAX_TRACKED_KEYS + 1;
        Iterator<String> keyIt = attemptsByKey.keySet().iterator();
        while (excess > 0 && keyIt.hasNext()) {
            keyIt.next();
            keyIt.remove();
            excess--;
        }
    }

    private void pruneExpired(Deque<Instant> timestamps, Instant now) {
        Instant cutoff = now.minus(WINDOW);
        while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
            timestamps.pollFirst();
        }
    }
}
