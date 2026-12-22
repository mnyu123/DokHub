package com.DokHub.backend.service;

import com.DokHub.backend.dto.LiveStatusResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@Slf4j
@Service
public class ChzzkLiveService {

    private static final String BASE_CHZZK_API_URL = "https://openapi.chzzk.naver.com/open/v1/lives";
    private static final String CHANNEL_API_URL = "https://openapi.chzzk.naver.com/open/v1/channels?channelIds=";
    private static final long FOLLOWER_CACHE_MILLIS = 600_000L;
    private static final LiveInfo OFFLINE = new LiveInfo(false, null, null, null, null);
    private static final String TARGET_CHANNEL_ID = "b68af124ae2f1743a1dcbf5e2ab41e0b";

    @Value("${chzzk.client.id:}")
    private String clientId;
    @Value("${chzzk.client.secret:}")
    private String clientSecret;
    @Value("${chzzk.live.enabled:true}")
    private boolean liveEnabled;
    @Value("${chzzk.live.cache-millis:120000}")
    private long cacheMillis = 120000L;

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final ChzzkChatService chzzkChatService;
    private final Object cacheLock = new Object();

    private final Object followerLock = new Object();

    private volatile LiveInfo cachedInfo = OFFLINE;
    private volatile long cachedAt;
    private volatile Integer cachedFollowerCount;
    private volatile long followerCachedAt;

    public ChzzkLiveService(
            RestTemplate restTemplate,
            ObjectMapper objectMapper,
            ChzzkChatService chzzkChatService) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.chzzkChatService = chzzkChatService;
    }

    public LiveStatusResponse getLiveStatus() {
        LiveInfo info = currentInfo();
        return new LiveStatusResponse(info.live() ? "on" : "off", info.title(), info.category(),
                info.viewerCount(), info.startedAt(), getFollowerCount());
    }

    public boolean isChannelLive() {
        return currentInfo().live();
    }

    private LiveInfo currentInfo() {
        long now = System.currentTimeMillis();
        if (now - cachedAt < cacheMillis) {
            return cachedInfo;
        }

        synchronized (cacheLock) {
            now = System.currentTimeMillis();
            if (now - cachedAt < cacheMillis) {
                return cachedInfo;
            }
            cachedInfo = fetchLiveInfo();
            cachedAt = System.currentTimeMillis();
            chzzkChatService.updateChatConnection(cachedInfo.live());
            return cachedInfo;
        }
    }

    private Integer getFollowerCount() {
        if (!isConfigured() || System.currentTimeMillis() - followerCachedAt < FOLLOWER_CACHE_MILLIS) {
            return cachedFollowerCount;
        }
        synchronized (followerLock) {
            if (System.currentTimeMillis() - followerCachedAt < FOLLOWER_CACHE_MILLIS) {
                return cachedFollowerCount;
            }
            try {
                ResponseEntity<String> response = restTemplate.exchange(
                        URI.create(CHANNEL_API_URL + TARGET_CHANNEL_ID), HttpMethod.GET, authorizedRequest(), String.class);
                for (JsonNode item : objectMapper.readTree(response.getBody()).path("content").path("data")) {
                    if (TARGET_CHANNEL_ID.equals(item.path("channelId").asText())) {
                        cachedFollowerCount = intOrNull(item.path("followerCount"));
                    }
                }
            } catch (Exception exception) {
                log.warn("[DOKHUB] Chzzk 팔로워 수 조회 실패: {}", exception.getMessage());
            }
            // 실패해도 다음 주기까지 기다려 요청마다 재시도하지 않습니다.
            followerCachedAt = System.currentTimeMillis();
            return cachedFollowerCount;
        }
    }

    private boolean isConfigured() {
        return liveEnabled && !isBlank(clientId) && !isBlank(clientSecret);
    }

    private HttpEntity<Void> authorizedRequest() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Client-Id", clientId);
        headers.add("Client-Secret", clientSecret);
        return new HttpEntity<>(headers);
    }

    private LiveInfo fetchLiveInfo() {
        if (!isConfigured()) {
            return OFFLINE;
        }

        try {
            HttpEntity<Void> entity = authorizedRequest();

            String nextToken = null;
            for (int pageCount = 1; pageCount <= 100; pageCount++) {
                StringBuilder url = new StringBuilder(BASE_CHZZK_API_URL).append("?size=20");
                if (!isBlank(nextToken)) {
                    url.append("&next=").append(URLEncoder.encode(nextToken, StandardCharsets.UTF_8));
                }

                ResponseEntity<String> response;
                try {
                    response = restTemplate.exchange(URI.create(url.toString()), HttpMethod.GET, entity, String.class);
                } catch (HttpClientErrorException exception) {
                    if (exception.getStatusCode() == HttpStatus.BAD_REQUEST
                            || exception.getStatusCode() == HttpStatus.TOO_MANY_REQUESTS) {
                        log.warn("[DOKHUB] Chzzk 라이브 조회 중단(status={})", exception.getStatusCode());
                        return cachedInfo;
                    }
                    throw exception;
                }

                JsonNode content = objectMapper.readTree(response.getBody()).path("content");
                JsonNode data = content.path("data");
                if (data.isArray()) {
                    for (JsonNode item : data) {
                        if (TARGET_CHANNEL_ID.equals(item.path("channelId").asText())) {
                            return new LiveInfo(true, textOrNull(item.path("liveTitle")),
                                    textOrNull(item.path("liveCategoryValue")),
                                    intOrNull(item.path("concurrentUserCount")),
                                    textOrNull(item.path("openDate")));
                        }
                    }
                }

                nextToken = content.path("page").path("next").asText(null);
                if (isBlank(nextToken)) {
                    return OFFLINE;
                }
            }
        } catch (Exception exception) {
            log.error("[DOKHUB] Chzzk 방송 상태 조회 실패", exception);
        }
        return cachedInfo;
    }

    private static String textOrNull(JsonNode node) {
        String value = node.asText("");
        return node.isNull() || value.isBlank() ? null : value;
    }

    private static Integer intOrNull(JsonNode node) {
        return node.isNumber() ? node.intValue() : null;
    }

    private record LiveInfo(boolean live, String title, String category, Integer viewerCount, String startedAt) {
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
