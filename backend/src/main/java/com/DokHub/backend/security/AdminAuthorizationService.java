package com.DokHub.backend.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class AdminAuthorizationService implements HandlerInterceptor {

    private static final int MAX_FAILURES = 5;
    // Isolated from public API traffic. Expiration starts at the first failure.
    private final Cache<String, AtomicInteger> failures;
    private final byte[] configuredKey;

    @Autowired
    public AdminAuthorizationService(@Value("${app.admin.api-key:}") String configuredKey) {
        this(configuredKey, Ticker.systemTicker());
    }

    AdminAuthorizationService(String configuredKey, Ticker ticker) {
        this.failures = Caffeine.newBuilder().ticker(ticker)
                .maximumSize(1024).expireAfterWrite(Duration.ofMinutes(5)).build();
        this.configuredKey = configuredKey == null
                ? new byte[0]
                : configuredKey.trim().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod method && method.hasMethodAnnotation(AdminOnly.class)) {
            requireAuthorized(request.getRemoteAddr(), request.getHeader("X-Admin-Key"));
        }
        return true;
    }

    synchronized void requireAuthorized(String client, String providedKey) {
        if (configuredKey.length == 0) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "관리 API 키가 설정되지 않았습니다.");
        }

        AtomicInteger attempts = failures.getIfPresent(client);
        if (attempts != null && attempts.get() >= MAX_FAILURES) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
        byte[] provided = providedKey == null
                ? new byte[0]
                : providedKey.trim().getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(configuredKey, provided)) {
            if (failures.get(client, ignored -> new AtomicInteger()).incrementAndGet() == MAX_FAILURES) {
                SecurityEvent.ADMIN_FAILURE_LIMIT.warn();
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "유효하지 않은 관리 API 키입니다.");
        }
        failures.invalidate(client);
    }
}
