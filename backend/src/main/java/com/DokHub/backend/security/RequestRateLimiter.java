package com.DokHub.backend.security;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

@Component
public class RequestRateLimiter {

    private static final int MAX_BUCKETS = 10_000;
    private final Map<String, WindowCounter> counters = new HashMap<>();
    private final Clock clock;
    private long nextCleanup;

    public RequestRateLimiter() {
        this(Clock.systemUTC());
    }

    RequestRateLimiter(Clock clock) {
        this.clock = clock;
    }

    public void requirePerMinute(String key, int limit) {
        if (!allow(key, limit, Duration.ofMinutes(1))) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
    }

    public synchronized boolean allow(String key, int limit, Duration window) {
        if (limit <= 0) {
            return false;
        }
        long windowMillis = Math.max(1, window.toMillis());
        long now = clock.millis();
        WindowCounter existing = counters.get(key);
        if (existing == null || existing.expiresAt <= now) {
            if (existing == null && counters.size() >= MAX_BUCKETS) {
                // At capacity, never scan the full map on every new address.
                if (now < nextCleanup) {
                    return false;
                }
                nextCleanup = now + 1000;
                counters.entrySet().removeIf(entry -> entry.getValue().expiresAt <= now);
                if (counters.size() >= MAX_BUCKETS) {
                    return false;
                }
            }
            counters.put(key, new WindowCounter(now + windowMillis));
            return true;
        }
        if (existing.count >= limit) {
            return false;
        }
        existing.count++;
        return true;
    }

    private static final class WindowCounter {
        private final long expiresAt;
        private int count = 1;

        private WindowCounter(long expiresAt) {
            this.expiresAt = expiresAt;
        }
    }
}
