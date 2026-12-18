package com.DokHub.backend.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/** Per-instance bounds for cache misses on the two public, caller-selected ID routes. */
@Component
public class YouTubeLookupBudget {
    // Keep the replay tab available even if the general search budget is spent.
    private static final String REPLAY_CHANNEL = "UCzdsBMcTdToWM4S72p49Dew";
    private final RequestRateLimiter budget = new RequestRateLimiter();
    private final Semaphore slots = new Semaphore(2);
    private final int channelLimit;
    private final int playlistLimit;

    public YouTubeLookupBudget(@Value("${youtube.public.channel-lookups-per-hour:8}") int channelLimit,
                               @Value("${youtube.public.playlist-lookups-per-hour:60}") int playlistLimit) {
        this.channelLimit = channelLimit;
        this.playlistLimit = playlistLimit;
    }

    public <T> T channel(String id, Supplier<T> lookup) {
        if (REPLAY_CHANNEL.equals(id)) {
            return fetch("replay", 4, lookup);
        }
        return fetch("channels", channelLimit, lookup);
    }

    private final Semaphore summarySlot = new Semaphore(1);

    @Value("${youtube.summary.lookups-per-six-hours:60}")
    private int summaryLimit = 60;

    public <T> T summary(Supplier<T> lookup) {
        if (!summarySlot.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
        try {
            if (!budget.allow("summary", summaryLimit, Duration.ofHours(6))) {
                SecurityEvent.YOUTUBE_LOOKUP_LIMIT.warn();
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
            }
            return lookup.get();
        } finally {
            summarySlot.release();
        }
    }

    public <T> T playlist(Supplier<T> lookup) {
        return fetch("playlists", playlistLimit, lookup);
    }

    private <T> T fetch(String bucket, int limit, Supplier<T> lookup) {
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
        try {
            if (!budget.allow(bucket, limit, Duration.ofHours(1))) {
                SecurityEvent.YOUTUBE_LOOKUP_LIMIT.warn();
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
            }
            return lookup.get();
        } finally {
            slots.release();
        }
    }
}
