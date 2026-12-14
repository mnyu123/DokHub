package com.DokHub.backend.service;

import com.DokHub.backend.dto.VideoInfoDto;
import com.DokHub.backend.dto.YouTubeChannelResponse;
import com.DokHub.backend.dto.YouTubeSearchResponse;
import com.DokHub.backend.security.YouTubeLookupBudget;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;     // ^^^ 추가
import org.springframework.scheduling.annotation.Scheduled; // ^^^ 추가
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Service
@Slf4j
public class YouTubeService {
    private final List<String> apiKeys;
    private final AtomicInteger currentKeyIndex = new AtomicInteger(0);
    private final RestTemplate restTemplate;
    private final YouTubeLookupBudget lookupBudget;

    // 로컬 캐시는 크기와 보관 시간을 제한합니다.
    private final Cache<String, List<VideoInfoDto>> recentVideosCache = Caffeine.newBuilder()
            .maximumSize(128).expireAfterWrite(Duration.ofHours(6)).build();
    private final Cache<String, String> thumbnailsCache = Caffeine.newBuilder()
            .maximumSize(256).expireAfterWrite(Duration.ofHours(6)).build();

    // 2025-09-06 : 플레이리스트 관리용 map 추가
    private final Cache<String, List<VideoInfoDto>> playlistItemsCache = Caffeine.newBuilder()
            .maximumSize(64).expireAfterWrite(Duration.ofHours(6)).build();

    // 2026-04-14 : 독케익 다시보기 플레이리스트 관리용 map 추가
    private final Cache<String, List<VideoInfoDto>> channelVideosCache = Caffeine.newBuilder()
            .maximumSize(128).expireAfterWrite(Duration.ofHours(6)).build();

    /**
     * 생성자에서는 properties 파일에 설정된 API 키 문자열(콤마 구분)을 받아 List로 변환합니다.
     */
    public YouTubeService(RestTemplate restTemplate,
                          @Value("${youtube.api.key}") String apiKeysStr,
                          YouTubeLookupBudget lookupBudget) {
        this.restTemplate = restTemplate;
        this.lookupBudget = lookupBudget;
        // 콤마로 구분된 API 키 문자열을 List로 변환 (공백제거)
        this.apiKeys = Arrays.stream(apiKeysStr.split(","))
                .map(String::trim)
                .filter(key -> !key.isEmpty())
                .collect(Collectors.toList());
        // 빈 키 방어
        if (this.apiKeys.isEmpty()) {
            throw new IllegalStateException("[DOKHUB] youtube.api.key 가 설정되지 않았습니다. 최소 1개 이상 등록하세요.");
        }
    }

    /**
     * 현재 사용 중인 API 키를 반환
     */
    private String getCurrentApiKey() {
        return apiKeys.get(currentKeyIndex.get());
    }

    /**
     * API 호출 한도 초과 등으로 인해 API 키를 전환하는 메서드
     */
    private void switchToNextApiKey() {
        int nextIndex = (currentKeyIndex.get() + 1) % apiKeys.size();
        currentKeyIndex.set(nextIndex);
        log.warn("[DOKHUB] YouTube API 한도 초과로 다음 키로 전환합니다. (index={})", nextIndex);
    }

    // RFC3339(Z, +09:00 등) 안전 파싱
    private LocalDateTime parsePublishedAt(String s) {
        if (s == null || s.isBlank()) return LocalDateTime.MIN;
        try {
            return OffsetDateTime.parse(s).toLocalDateTime();
        } catch (DateTimeParseException e) {
            try {
                return LocalDateTime.parse(s);
            } catch (DateTimeParseException ignored) {
                return LocalDateTime.MIN;
            }
        }
    }

    /**
     * 채널 썸네일을 배치로 가져오는 메서드
     * 이미 저장된 채널을 제외하고 필요한 썸네일만 조회합니다.
     */
    public synchronized Map<String, String> getChannelThumbnailsBatch(List<String> channelIds) {
        Map<String, String> result = new HashMap<>();
        List<String> missingIds = new ArrayList<>();
        for (String channelId : channelIds) {
            if (channelId == null || channelId.isBlank()) {
                continue;
            }
            String thumbnail = thumbnailsCache.getIfPresent(channelId);
            if (thumbnail != null) {
                result.put(channelId, thumbnail);
            } else if (!missingIds.contains(channelId)) {
                missingIds.add(channelId);
            }
        }
        if (!missingIds.isEmpty()) {
            result.putAll(fetchChannelThumbnails(missingIds));
        }
        return result;
    }

    private Map<String, String> fetchChannelThumbnails(List<String> channelIds) {
        if (channelIds.isEmpty()) {
            return Collections.emptyMap();
        }

        String joinedIds = String.join(",", channelIds);
        String url = "https://www.googleapis.com/youtube/v3/channels"
                + "?part=snippet"
                + "&id=" + joinedIds
                + "&key=" + getCurrentApiKey();

        try {
            YouTubeChannelResponse response = restTemplate.getForObject(url, YouTubeChannelResponse.class);

            /* 기존코드 주석처리
            Map<String, String> resultMap = response.getItems().stream().collect(Collectors.toMap(
                    YouTubeChannelResponse.Item::getId,
                    item -> item.getSnippet().getThumbnails().getDefaultThumbnail().getUrl()
            ));
            */

            if (response == null || response.getItems() == null) return Collections.emptyMap();
            Map<String, String> resultMap = response.getItems().stream().collect(Collectors.toMap(
                    YouTubeChannelResponse.Item::getId,
                    item -> {
                        if (item.getSnippet() == null || item.getSnippet().getThumbnails() == null || item.getSnippet().getThumbnails().getDefaultThumbnail() == null) {
                            return "";
                        }
                        return item.getSnippet().getThumbnails().getDefaultThumbnail().getUrl();
                    }
            ));

            // 로컬 캐시에 저장
            channelIds.forEach(channelId -> resultMap.putIfAbsent(channelId, ""));
            thumbnailsCache.putAll(resultMap);
            return resultMap;
        } catch (RestClientException e) {
            // 호출 한도 초과(quota) 등의 경우 메시지에 "quota"가 포함되어 있으면 API 키 전환 후 재시도
            if (e.getMessage() != null && e.getMessage().toLowerCase().contains("quota")) {
                switchToNextApiKey();
                try {
                    url = "https://www.googleapis.com/youtube/v3/channels"
                            + "?part=snippet"
                            + "&id=" + joinedIds
                            + "&key=" + getCurrentApiKey();
                    YouTubeChannelResponse response = restTemplate.getForObject(url, YouTubeChannelResponse.class);
                    Map<String, String> resultMap = response.getItems().stream().collect(Collectors.toMap(
                            YouTubeChannelResponse.Item::getId,
                            item -> item.getSnippet().getThumbnails().getDefaultThumbnail().getUrl()
                    ));
                    channelIds.forEach(channelId -> resultMap.putIfAbsent(channelId, ""));
                    thumbnailsCache.putAll(resultMap);
                    return resultMap;
                } catch (Exception ex) {
                    return Collections.emptyMap();
                }
            }
            return Collections.emptyMap();
        }
    }

    /**
     * 단일 채널의 썸네일을 가져오며 로컬 캐시를 우선적으로 활용하는 편의 메서드
     */
    public String getChannelThumbnailCached(String channelId) {
        Map<String, String> batchResult = getChannelThumbnailsBatch(Collections.singletonList(channelId));
        return batchResult.getOrDefault(channelId, "");
    }

    /**
     * 특정 채널의 최근 비디오 리스트를 가져오는 메서드
     * 동일한 채널의 동시 요청은 한 번만 조회합니다.
     */
    public List<VideoInfoDto> getRecentVideos(String channelId) {
        if (channelId == null || channelId.isEmpty()) {
            return Collections.emptyList();
        }
        return recentVideosCache.get(channelId, this::fetchRecentVideosFromApi);
    }

    /**
     * 캐시된 최근 비디오 리스트를 우선적으로 반환하는 편의 메서드
     */
    public List<VideoInfoDto> getRecentVideosCached(String channelId) {
        if (channelId == null || channelId.isEmpty()) {
            return Collections.emptyList();
        }
        return getRecentVideos(channelId);
    }

    /**
     * 실제 YouTube API를 호출하여 최근 비디오 목록을 가져오는 내부 메서드
     */
    private List<VideoInfoDto> fetchRecentVideosFromApi(String channelId) {
        String url = "https://www.googleapis.com/youtube/v3/search"
                + "?part=snippet"
                + "&channelId=" + channelId
                + "&maxResults=3"
                + "&order=date"
                + "&type=video"
                + "&key=" + getCurrentApiKey();

        try {
            YouTubeSearchResponse response = restTemplate.getForObject(url, YouTubeSearchResponse.class);
            return response.getItems().stream().map(item -> new VideoInfoDto(
                    item.getId().getVideoId(),
                    item.getSnippet().getTitle(),
                    LocalDateTime.parse(item.getSnippet().getPublishedAt(), DateTimeFormatter.ISO_DATE_TIME),
                    item.getSnippet().getThumbnails().getDefaultThumbnail().getUrl()
            )).collect(Collectors.toList());
        } catch (RestClientException e) {
            if (e.getMessage() != null && e.getMessage().toLowerCase().contains("quota")) {
                switchToNextApiKey();
                try {
                    url = "https://www.googleapis.com/youtube/v3/search"
                            + "?part=snippet"
                            + "&channelId=" + channelId
                            + "&maxResults=3"
                            + "&order=date"
                            + "&type=video"
                            + "&key=" + getCurrentApiKey();
                    YouTubeSearchResponse response = restTemplate.getForObject(url, YouTubeSearchResponse.class);
                    return response.getItems().stream().map(item -> new VideoInfoDto(
                            item.getId().getVideoId(),
                            item.getSnippet().getTitle(),
                            LocalDateTime.parse(item.getSnippet().getPublishedAt(), DateTimeFormatter.ISO_DATE_TIME),
                            item.getSnippet().getThumbnails().getDefaultThumbnail().getUrl()
                    )).collect(Collectors.toList());
                } catch (Exception ex) {
                    return Collections.emptyList();
                }
            }
            return Collections.emptyList();
        }
    }

    /**
     * 실제 YouTube API를 호출하여 독케익 다시보기 목록을 가져오는 메소드
     */
    private List<VideoInfoDto> fetchChannelVideosFromApi(String channelId, int maxResults) {
        String url = "https://www.googleapis.com/youtube/v3/search"
                + "?part=snippet"
                + "&channelId=" + channelId
                + "&maxResults=" + maxResults
                + "&order=date"
                + "&type=video"
                + "&key=" + getCurrentApiKey();

        try {
            YouTubeSearchResponse response = restTemplate.getForObject(url, YouTubeSearchResponse.class);
            if (response == null || response.getItems() == null) {
                return Collections.emptyList();
            }

            return response.getItems().stream()
                    .map(item -> new VideoInfoDto(
                            item.getId().getVideoId(),
                            item.getSnippet().getTitle(),
                            LocalDateTime.parse(item.getSnippet().getPublishedAt(), DateTimeFormatter.ISO_DATE_TIME),
                            item.getSnippet().getThumbnails().getDefaultThumbnail().getUrl()
                    ))
                    .collect(Collectors.toList());

        } catch (RestClientException e) {
            if (e.getMessage() != null && e.getMessage().toLowerCase().contains("quota")) {
                switchToNextApiKey();
                try {
                    url = "https://www.googleapis.com/youtube/v3/search"
                            + "?part=snippet"
                            + "&channelId=" + channelId
                            + "&maxResults=" + maxResults
                            + "&order=date"
                            + "&type=video"
                            + "&key=" + getCurrentApiKey();

                    YouTubeSearchResponse response = restTemplate.getForObject(url, YouTubeSearchResponse.class);
                    if (response == null || response.getItems() == null) {
                        return Collections.emptyList();
                    }

                    return response.getItems().stream()
                            .map(item -> new VideoInfoDto(
                                    item.getId().getVideoId(),
                                    item.getSnippet().getTitle(),
                                    LocalDateTime.parse(item.getSnippet().getPublishedAt(), DateTimeFormatter.ISO_DATE_TIME),
                                    item.getSnippet().getThumbnails().getDefaultThumbnail().getUrl()
                            ))
                            .collect(Collectors.toList());

                } catch (Exception ex) {
                    return Collections.emptyList();
                }
            }
            return Collections.emptyList();
        }
    }

    /**
     * 재생목록 아이템(최대 50) 캐시 우선 반환
     */
    public List<VideoInfoDto> getPlaylistItemsCached(String playlistId, int maxResults) {
        return getPlaylistItems(playlistId, maxResults);
    }

    /**
     * 유튜브 독케익 다시보기 전용으로 다시 만든 서비스 2026.04.14
     */
    public List<VideoInfoDto> getChannelVideosCached(String channelId, int maxResults) {
        return getChannelVideos(channelId, maxResults);
    }

    public List<VideoInfoDto> getChannelVideos(String channelId, int maxResults) {
        if (channelId == null || channelId.isBlank()) {
            return Collections.emptyList();
        }

        int clamped = Math.max(1, Math.min(maxResults, 25));
        // Share one upstream result across all requested page sizes.
        List<VideoInfoDto> items = channelVideosCache.get(channelId,
                id -> lookupBudget.channel(id, () -> fetchChannelVideosFromApi(id, 25)));
        return items.stream().limit(clamped).toList();
    }

    /**
     * 유튜브 재생목록 전용으로 만든 서비스
     */
    public List<VideoInfoDto> getPlaylistItems(String playlistId, int maxResults) {
        if (playlistId == null || playlistId.isBlank()) return Collections.emptyList();
        int clamped = Math.max(1, Math.min(maxResults, 50));
        List<VideoInfoDto> items = playlistItemsCache.get(playlistId, id -> {
            List<VideoInfoDto> fetchedItems = lookupBudget.playlist(() -> fetchPlaylistItems(id, 50));
            return fetchedItems.isEmpty() ? null : fetchedItems;
        });
        return items == null ? Collections.emptyList() : items.stream().limit(clamped).toList();
    }

    private List<VideoInfoDto> fetchPlaylistItems(String playlistId, int clamped) {
        String url = "https://www.googleapis.com/youtube/v3/playlistItems"
                + "?part=snippet"
                + "&playlistId=" + playlistId
                + "&maxResults=" + clamped
                + "&key=" + getCurrentApiKey();
        try {
            com.DokHub.backend.dto.YouTubePlaylistItemsResponse resp =
                    restTemplate.getForObject(url, com.DokHub.backend.dto.YouTubePlaylistItemsResponse.class);
            if (resp == null || resp.getItems() == null) return Collections.emptyList();
            return resp.getItems().stream()
                    .map(it -> {
                        var sn = it.getSnippet();
                        String vid = (sn != null && sn.getResourceId() != null) ? sn.getResourceId().getVideoId() : null;
                        String title = (sn != null) ? sn.getTitle() : null;
                        String thumb = (sn != null && sn.getThumbnails() != null && sn.getThumbnails().getDefaultThumbnail() != null)
                                ? sn.getThumbnails().getDefaultThumbnail().getUrl() : "";
                        return new VideoInfoDto(
                                vid,
                                title,
                                parsePublishedAt(sn != null ? sn.getPublishedAt() : null),
                                thumb
                        );
                    })
                    .filter(v -> v.getVideoId() != null && !v.getVideoId().isBlank())
                    .collect(Collectors.toList());
        } catch (org.springframework.web.client.RestClientException e) {
            if (e.getMessage() != null && e.getMessage().toLowerCase().contains("quota")) {
                switchToNextApiKey();
                try {
                    url = "https://www.googleapis.com/youtube/v3/playlistItems"
                            + "?part=snippet"
                            + "&playlistId=" + playlistId
                            + "&maxResults=" + clamped
                            + "&key=" + getCurrentApiKey();
                    var resp = restTemplate.getForObject(url, com.DokHub.backend.dto.YouTubePlaylistItemsResponse.class);
                    if (resp == null || resp.getItems() == null) return Collections.emptyList();
                    return resp.getItems().stream()
                            .map(it -> {
                                var sn = it.getSnippet();
                                String vid = (sn != null && sn.getResourceId() != null) ? sn.getResourceId().getVideoId() : null;
                                String title = (sn != null) ? sn.getTitle() : null;
                                String thumb = (sn != null && sn.getThumbnails() != null && sn.getThumbnails().getDefaultThumbnail() != null)
                                        ? sn.getThumbnails().getDefaultThumbnail().getUrl() : "";
                                return new VideoInfoDto(
                                        vid,
                                        title,
                                        parsePublishedAt(sn != null ? sn.getPublishedAt() : null),
                                        thumb
                                );
                            })
                            .filter(v -> v.getVideoId() != null && !v.getVideoId().isBlank())
                            .collect(Collectors.toList());
                } catch (Exception ignore) {
                    return Collections.emptyList();
                }
            }
            return Collections.emptyList();
        }
    }

    /**
     * 주기적으로 전체 캐시를 갱신(무효화)하는 스케줄 메서드 (6시간마다 실행)
     */
    @Scheduled(fixedRate = 21600000) // 6시간 마다 실행
    @CacheEvict(value = "aiChannelSummary", allEntries = true)
    public void refreshCache() {
        recentVideosCache.invalidateAll();
        thumbnailsCache.invalidateAll();
        playlistItemsCache.invalidateAll(); // 재생목록 캐시 비우기 추가
        channelVideosCache.invalidateAll(); // 독케익 다시보기 캐시 비우기 추가
        log.info("[DOKHUB] YouTube 캐시를 갱신했습니다.");
    }

    /**
     * 특정 채널의 '최근 영상' 캐시를 강제로 비우는 메서드
     */
    public void clearRecentVideosCache(String channelId) {
        recentVideosCache.invalidate(channelId);
        log.info("[DOKHUB] 채널 최근 영상 캐시를 비웠습니다. channelId={}", channelId);
    }

    /**
     * 특정 채널들의 썸네일 캐시를 강제로 비우는 메서드
     */
    public void clearThumbnailsCache(List<String> channelIds) {
        thumbnailsCache.invalidateAll(channelIds);
        log.info("[DOKHUB] 채널 썸네일 캐시를 비웠습니다. count={}", channelIds.size());
    }
}
