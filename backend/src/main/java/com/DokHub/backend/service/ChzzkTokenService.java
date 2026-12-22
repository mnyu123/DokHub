package com.DokHub.backend.service;

import com.DokHub.backend.entity.ChzzkTokenEntity;
import com.DokHub.backend.repository.ChzzkTokenRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 치지직은 최근 90일간 API Scope 사용량이 0인 앱을 삭제합니다.
 * 하루에 한 번 토큰을 갱신하고 '유저 정보 조회' Scope를 호출해 앱을 유지합니다.
 */
@Slf4j
@Service
public class ChzzkTokenService {

    static final String TOKEN_URL = "https://openapi.chzzk.naver.com/auth/v1/token";
    static final String USER_URL = "https://openapi.chzzk.naver.com/open/v1/users/me";
    private static final String LOGIN_URL = "https://chzzk.naver.com/account-interlock";
    private static final int ROW_ID = 1;
    private static final int IV_LENGTH = 12;
    private static final long REFRESH_INTERVAL_MILLIS = Duration.ofHours(24).toMillis();
    private static final long STATE_TTL_MILLIS = Duration.ofMinutes(10).toMillis();

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final ChzzkTokenRepository repository;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final SecureRandom random = new SecureRandom();

    private String pendingState;
    private long pendingStateExpiresAt;
    private volatile boolean loginRequired;

    public ChzzkTokenService(
            RestTemplate restTemplate,
            ObjectMapper objectMapper,
            ChzzkTokenRepository repository,
            @Value("${chzzk.client.id:}") String clientId,
            @Value("${chzzk.client.secret:}") String clientSecret,
            @Value("${chzzk.oauth.redirect-uri:}") String redirectUri) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.repository = repository;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri;
    }

    /** 관리자에게만 발급하는 로그인 주소입니다. state는 10분 동안 한 번만 유효합니다. */
    public synchronized String createLoginUrl() {
        if (!isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "치지직 앱 정보가 설정되지 않았습니다.");
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        pendingState = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        pendingStateExpiresAt = System.currentTimeMillis() + STATE_TTL_MILLIS;
        return LOGIN_URL + "?clientId=" + encode(clientId)
                + "&redirectUri=" + encode(redirectUri) + "&state=" + pendingState;
    }

    /** 로그인 결과로 받은 코드를 토큰으로 바꿔 저장하고 채널 이름을 반환합니다. */
    public synchronized String completeLogin(String code, String state) {
        if (pendingState == null || System.currentTimeMillis() > pendingStateExpiresAt
                || !MessageDigest.isEqual(pendingState.getBytes(StandardCharsets.UTF_8),
                        state.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "로그인 요청이 만료되었거나 올바르지 않습니다.");
        }
        pendingState = null;
        try {
            return exchangeAndUse(Map.of("grantType", "authorization_code", "code", code, "state", state));
        } catch (Exception exception) {
            log.warn("[DOKHUB] Chzzk 로그인 처리 실패: {}", describe(exception));
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "치지직 로그인 처리에 실패했습니다.");
        }
    }

    // 고정 시각 대신 경과 시간으로 판단해, 서버가 꺼져 있던 동안 밀린 갱신도 처리합니다.
    @Scheduled(initialDelay = 60_000, fixedDelay = 3_600_000)
    public synchronized void refreshIfDue() {
        if (!isConfigured() || loginRequired) {
            return;
        }
        try {
            ChzzkTokenEntity saved = repository.findById(ROW_ID).orElse(null);
            if (saved == null || System.currentTimeMillis() - saved.getRefreshedAt() < REFRESH_INTERVAL_MILLIS) {
                return;
            }
            exchangeAndUse(Map.of("grantType", "refresh_token",
                    "refreshToken", decrypt(saved.getEncryptedRefreshToken())));
            log.info("[DOKHUB] Chzzk 앱 유지용 토큰 갱신 및 유저 정보 조회 완료");
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            loginRequired = true;
            log.error("[DOKHUB] 저장된 Chzzk 토큰을 읽을 수 없습니다. 다시 로그인해 주세요.");
        } catch (HttpClientErrorException.BadRequest | HttpClientErrorException.Unauthorized exception) {
            loginRequired = true;
            log.error("[DOKHUB] Chzzk 토큰이 거부되었습니다. 다시 로그인해 주세요: {}", describe(exception));
        } catch (Exception exception) {
            log.warn("[DOKHUB] Chzzk 토큰 갱신 실패, 1시간 뒤 다시 확인합니다: {}", describe(exception));
        }
    }

    public Map<String, Object> getStatus() {
        ChzzkTokenEntity saved = repository.findById(ROW_ID).orElse(null);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("connected", saved != null && !loginRequired);
        status.put("refreshedAt", saved == null ? null : saved.getRefreshedAt());
        status.put("lastUsedAt", saved == null ? null : saved.getLastUsedAt());
        return status;
    }

    private String exchangeAndUse(Map<String, String> grant) throws IOException, GeneralSecurityException {
        Map<String, String> body = new LinkedHashMap<>(grant);
        body.put("clientId", clientId);
        body.put("clientSecret", clientSecret);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        JsonNode token = content(restTemplate.exchange(
                TOKEN_URL, HttpMethod.POST, new HttpEntity<>(body, headers), String.class).getBody());
        String accessToken = token.path("accessToken").asText("");
        String refreshToken = token.path("refreshToken").asText("");
        if (accessToken.isBlank() || refreshToken.isBlank()) {
            throw new IOException("토큰 응답에 필요한 값이 없습니다.");
        }

        // Refresh Token은 일회용이므로 다른 호출보다 먼저 새 값을 저장합니다.
        ChzzkTokenEntity entity = repository.findById(ROW_ID).orElseGet(ChzzkTokenEntity::new);
        entity.setId(ROW_ID);
        entity.setEncryptedRefreshToken(encrypt(refreshToken));
        entity.setRefreshedAt(System.currentTimeMillis());
        save(entity);
        loginRequired = false;

        HttpHeaders userHeaders = new HttpHeaders();
        userHeaders.setBearerAuth(accessToken);
        String channelName;
        try {
            channelName = content(restTemplate.exchange(
                    USER_URL, HttpMethod.GET, new HttpEntity<>(userHeaders), String.class).getBody())
                    .path("channelName").asText("");
        } catch (HttpClientErrorException exception) {
            // 토큰은 정상이므로 재로그인 대상으로 처리하지 않습니다. 주로 Scope 미승인입니다.
            throw new IOException("유저 정보 조회 실패(status=" + exception.getStatusCode() + ")");
        }
        entity.setLastUsedAt(System.currentTimeMillis());
        repository.save(entity);
        return channelName;
    }

    private void save(ChzzkTokenEntity entity) {
        for (int attempt = 1; ; attempt++) {
            try {
                repository.save(entity);
                return;
            } catch (RuntimeException exception) {
                if (attempt == 3) {
                    throw exception;
                }
            }
        }
    }

    private JsonNode content(String body) throws IOException {
        return objectMapper.readTree(body == null ? "{}" : body).path("content");
    }

    private boolean isConfigured() {
        return !clientId.isBlank() && !clientSecret.isBlank() && !redirectUri.isBlank();
    }

    // 앱이 바뀌면 기존 토큰도 무효가 되므로 Client Secret에서 암호화 키를 만듭니다.
    private SecretKeySpec encryptionKey() throws GeneralSecurityException {
        return new SecretKeySpec(MessageDigest.getInstance("SHA-256")
                .digest(("dokhub-chzzk-token:" + clientSecret).getBytes(StandardCharsets.UTF_8)), "AES");
    }

    String encrypt(String value) throws GeneralSecurityException {
        byte[] iv = new byte[IV_LENGTH];
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(), new GCMParameterSpec(128, iv));
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        byte[] result = Arrays.copyOf(iv, IV_LENGTH + encrypted.length);
        System.arraycopy(encrypted, 0, result, IV_LENGTH, encrypted.length);
        return Base64.getEncoder().encodeToString(result);
    }

    String decrypt(String value) throws GeneralSecurityException {
        byte[] bytes = Base64.getDecoder().decode(value);
        if (bytes.length <= IV_LENGTH) {
            throw new IllegalArgumentException("암호화된 토큰이 너무 짧습니다.");
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), new GCMParameterSpec(128, bytes, 0, IV_LENGTH));
        return new String(cipher.doFinal(bytes, IV_LENGTH, bytes.length - IV_LENGTH), StandardCharsets.UTF_8);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** 응답 본문이나 토큰이 로그에 남지 않도록 상태 코드와 예외 종류만 기록합니다. */
    private static String describe(Exception exception) {
        if (exception instanceof HttpClientErrorException http) {
            return "status=" + http.getStatusCode();
        }
        return exception instanceof IOException && exception.getClass() == IOException.class
                ? exception.getMessage() : exception.getClass().getSimpleName();
    }
}
