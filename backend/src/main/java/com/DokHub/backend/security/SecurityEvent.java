package com.DokHub.backend.security;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;

/** Only fixed labels, never request headers, credentials, addresses or URLs. */
@Slf4j
public enum SecurityEvent {
    ADMIN_FAILURE_LIMIT, DECOY_ACCESS, YOUTUBE_LOOKUP_LIMIT;

    private static final RequestRateLimiter LOG_LIMIT = new RequestRateLimiter();

    public void warn() {
        if (LOG_LIMIT.allow(name(), 1, Duration.ofMinutes(1))) {
            log.warn("[DOKHUB-SECURITY] {}", name());
        }
    }
}
