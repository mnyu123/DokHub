package com.DokHub.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminAuthorizationServiceTest {

    @Test
    void acceptsMatchingKey() {
        AdminAuthorizationService service = new AdminAuthorizationService("test-key");
        assertDoesNotThrow(() -> service.requireAuthorized("client", "test-key"));
    }

    @Test
    void rejectsMissingOrWrongKey() {
        AdminAuthorizationService service = new AdminAuthorizationService("test-key");
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> service.requireAuthorized("client", null)).getStatusCode());
        assertThrows(ResponseStatusException.class, () -> service.requireAuthorized("client", "wrong-key"));
    }

    @Test
    void rejectsRequestsWhenServerKeyIsNotConfigured() {
        AdminAuthorizationService service = new AdminAuthorizationService("");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                () -> service.requireAuthorized("client", "anything")).getStatusCode());
    }

    @Test
    void successResetsFailuresAndLockoutOnlyAffectsOneClient() {
        AtomicLong now = new AtomicLong();
        AdminAuthorizationService service = new AdminAuthorizationService("test-key", now::get);
        for (int i = 0; i < 4; i++) {
            assertThrows(ResponseStatusException.class, () -> service.requireAuthorized("client", null));
        }
        service.requireAuthorized("client", "test-key");
        for (int i = 0; i < 5; i++) {
            assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                    () -> service.requireAuthorized("client", null)).getStatusCode());
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(ResponseStatusException.class,
                () -> service.requireAuthorized("client", "test-key")).getStatusCode());
        assertDoesNotThrow(() -> service.requireAuthorized("other", "test-key"));
        now.set(Duration.ofMinutes(5).toNanos());
        assertDoesNotThrow(() -> service.requireAuthorized("client", "test-key"));
    }
}
