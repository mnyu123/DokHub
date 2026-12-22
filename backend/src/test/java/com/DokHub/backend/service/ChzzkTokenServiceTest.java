package com.DokHub.backend.service;

import com.DokHub.backend.entity.ChzzkTokenEntity;
import com.DokHub.backend.repository.ChzzkTokenRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class ChzzkTokenServiceTest {

    private final ChzzkTokenRepository repository = mock(ChzzkTokenRepository.class);
    private ChzzkTokenEntity stored;
    private MockRestServiceServer server;
    private ChzzkTokenService service;

    @BeforeEach
    void setUp() {
        RestTemplate template = new RestTemplate();
        server = MockRestServiceServer.bindTo(template).build();
        service = new ChzzkTokenService(template, new ObjectMapper(), repository,
                "id", "secret", "https://example.test/callback");
        when(repository.findById(1)).thenAnswer(call -> Optional.ofNullable(stored));
        when(repository.save(any())).thenAnswer(call -> stored = call.getArgument(0));
    }

    @Test
    void loginStoresEncryptedTokenAndStateWorksOnlyOnce() throws Exception {
        expectToken("authorization_code", "refresh-1");
        expectUser();
        String state = state();

        assertThrows(ResponseStatusException.class, () -> service.completeLogin("code", "wrong"));
        assertEquals("tester", service.completeLogin("code", state));
        assertThrows(ResponseStatusException.class, () -> service.completeLogin("code", state));

        assertFalse(stored.getEncryptedRefreshToken().contains("refresh-1"));
        assertEquals("refresh-1", service.decrypt(stored.getEncryptedRefreshToken()));
        assertNotNull(stored.getLastUsedAt());
        server.verify();
    }

    @Test
    void refreshesOnlyAfterOneDayAndRotatesTheToken() throws Exception {
        store("refresh-1", Duration.ofHours(23));
        service.refreshIfDue();

        store("refresh-1", Duration.ofDays(3));
        server.expect(requestTo(ChzzkTokenService.TOKEN_URL))
                .andExpect(jsonPath("$.grantType").value("refresh_token"))
                .andExpect(jsonPath("$.refreshToken").value("refresh-1"))
                .andRespond(withSuccess(tokenBody("refresh-2"), MediaType.APPLICATION_JSON));
        expectUser();
        service.refreshIfDue();
        service.refreshIfDue();

        assertEquals("refresh-2", service.decrypt(stored.getEncryptedRefreshToken()));
        server.verify();
    }

    @Test
    void keepsNewTokenWhenUserLookupFails() throws Exception {
        store("refresh-1", Duration.ofDays(2));
        expectToken("refresh_token", "refresh-2");
        server.expect(requestTo(ChzzkTokenService.USER_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        service.refreshIfDue();

        assertEquals("refresh-2", service.decrypt(stored.getEncryptedRefreshToken()));
        assertNull(stored.getLastUsedAt());
        assertEquals(true, service.getStatus().get("connected"));
        server.verify();
    }

    @Test
    void retriesServerErrorsButStopsWhenTokenIsRejected() throws Exception {
        store("refresh-1", Duration.ofDays(2));
        server.expect(requestTo(ChzzkTokenService.TOKEN_URL)).andRespond(withServerError());
        server.expect(requestTo(ChzzkTokenService.TOKEN_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        service.refreshIfDue();
        assertEquals(true, service.getStatus().get("connected"));
        service.refreshIfDue();
        assertEquals(false, service.getStatus().get("connected"));
        service.refreshIfDue();

        server.verify();
        verify(repository, never()).save(any());
    }

    private String state() {
        String url = service.createLoginUrl();
        assertTrue(url.contains("redirectUri=https%3A%2F%2Fexample.test%2Fcallback"));
        assertFalse(url.contains("secret"));
        return url.substring(url.indexOf("&state=") + 7);
    }

    private void store(String token, Duration age) throws Exception {
        stored = new ChzzkTokenEntity();
        stored.setId(1);
        stored.setEncryptedRefreshToken(service.encrypt(token));
        stored.setRefreshedAt(System.currentTimeMillis() - age.toMillis());
    }

    private void expectToken(String grantType, String refreshToken) {
        server.expect(requestTo(ChzzkTokenService.TOKEN_URL))
                .andExpect(jsonPath("$.grantType").value(grantType))
                .andRespond(withSuccess(tokenBody(refreshToken), MediaType.APPLICATION_JSON));
    }

    private void expectUser() {
        server.expect(requestTo(ChzzkTokenService.USER_URL))
                .andExpect(header("Authorization", "Bearer access"))
                .andRespond(withSuccess("{\"code\":200,\"content\":{\"channelId\":\"c\",\"channelName\":\"tester\"}}",
                        MediaType.APPLICATION_JSON));
    }

    private static String tokenBody(String refreshToken) {
        return "{\"code\":200,\"content\":{\"accessToken\":\"access\",\"refreshToken\":\"" + refreshToken
                + "\",\"tokenType\":\"Bearer\",\"expiresIn\":\"86400\"}}";
    }
}
