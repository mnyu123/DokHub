package com.DokHub.backend.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RequestRateLimiterTest {

    @Test
    void windowRunsFromFirstRequestAndBlockedRequestsDoNotExtendIt() {
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenReturn(59_950L, 60_001L, 119_949L, 119_950L);
        RequestRateLimiter limiter = new RequestRateLimiter(clock);
        assertTrue(limiter.allow("client", 1, Duration.ofMinutes(1)));
        assertFalse(limiter.allow("client", 1, Duration.ofMinutes(1)));
        assertFalse(limiter.allow("client", 1, Duration.ofMinutes(1)));
        assertTrue(limiter.allow("client", 1, Duration.ofMinutes(1)));
    }

    @Test
    void rejectsNewClientsAtCapacityWithoutResettingExistingLimits() {
        RequestRateLimiter limiter = new RequestRateLimiter();
        for (int index = 0; index < 10_000; index++) {
            assertTrue(limiter.allow("client-" + index, 1, Duration.ofDays(1)));
        }
        assertFalse(limiter.allow("extra-client", 1, Duration.ofDays(1)));
        assertFalse(limiter.allow("client-0", 1, Duration.ofDays(1)));
    }

    @Test
    void blocksRequestsOverTheWindowLimit() {
        RequestRateLimiter limiter = new RequestRateLimiter();

        assertTrue(limiter.allow("client", 2, Duration.ofMinutes(1)));
        assertTrue(limiter.allow("client", 2, Duration.ofMinutes(1)));
        assertFalse(limiter.allow("client", 2, Duration.ofMinutes(1)));
    }
}
