package com.DokHub.backend.service;

import com.DokHub.backend.dto.YouTubeSearchResponse;
import com.DokHub.backend.security.YouTubeLookupBudget;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.github.benmanes.caffeine.cache.Cache;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class YouTubeServiceTest {

    @Test
    void latestFiveClipsShareOneSearch() {
        RestTemplate template = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(template).build();
        YouTubeService service = new YouTubeService(template, "test-key", new YouTubeLookupBudget(8, 60));
        server.expect(requestTo("https://www.googleapis.com/youtube/v3/search?part=snippet&channelId=clip&maxResults=5&order=date&type=video&key=test-key"))
                .andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));
        service.getRecentVideosCached("clip");
        service.getRecentVideosCached("clip");
        server.verify();
    }

    @Test
    void transientFailureDoesNotReplaceSixHourSearchResults() {
        RestTemplate template = mock(RestTemplate.class);
        YouTubeSearchResponse empty = new YouTubeSearchResponse();
        empty.setItems(List.of());
        when(template.getForObject(anyString(), eq(YouTubeSearchResponse.class)))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenReturn(empty);
        YouTubeService service = new YouTubeService(template, "test-key", new YouTubeLookupBudget(8, 60));
        service.getRecentVideos("first");
        service.getChannelVideos("second", 25);
        service.getRecentVideos("first");
        assertThrows(ResponseStatusException.class, () -> service.getSummaryVideos("second"));
        verify(template, times(2)).getForObject(anyString(), eq(YouTubeSearchResponse.class));
        ((Cache<?, ?>) ReflectionTestUtils.getField(service, "failedSearches")).invalidateAll();
        for (int i = 0; i < 2; i++) {
            service.getRecentVideos("first");
            service.getChannelVideos("second", 25);
        }
        verify(template, times(4)).getForObject(anyString(), eq(YouTubeSearchResponse.class));
    }

    @Test
    void summaryHasIndependentBoundedBudget() {
        YouTubeLookupBudget budget = new YouTubeLookupBudget(1, 1);
        for (int i = 0; i < 60; i++) {
            assertEquals("ok", budget.summary(() -> "ok"));
        }
        assertThrows(ResponseStatusException.class, () -> budget.summary(() -> "unexpected"));
        assertEquals("ok", budget.channel("public", () -> "ok"));
    }

    @Test
    void publicLookupsRejectExcessWorkAndReleaseSlotsAfterFailure() throws Exception {
        YouTubeLookupBudget budget = new YouTubeLookupBudget(8, 60);
        CountDownLatch started = new CountDownLatch(2);
        CompletableFuture<String> release = new CompletableFuture<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 2; i++) {
                pool.submit(() -> budget.playlist(() -> {
                    started.countDown();
                    return release.join();
                }));
            }
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(ResponseStatusException.class,
                    () -> budget.channel("other", () -> "unexpected")).getStatusCode());
        } finally {
            release.complete("done");
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
        for (int i = 0; i < 2; i++) {
            assertThrows(IllegalStateException.class,
                    () -> budget.playlist(() -> { throw new IllegalStateException(); }));
        }
        assertEquals("ok", budget.playlist(() -> "ok"));
    }

    @Test
    void pageSizesShareCacheAndPublicLimitDoesNotConsumeReplayOrPlaylistBudget() {
        RestTemplate template = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(template).build();
        YouTubeService service = new YouTubeService(template, "test-key", new YouTubeLookupBudget(1, 1));
        String video = """
                {"id":{"videoId":"one"},"snippet":{"title":"first","publishedAt":"2026-01-01T00:00:00Z",
                "thumbnails":{"default":{"url":"thumb"}}}}
                """;
        server.expect(requestTo("https://www.googleapis.com/youtube/v3/search?part=snippet&channelId=first&maxResults=25&order=date&type=video&key=test-key"))
                .andRespond(withSuccess("{\"items\":[" + video + "," + video + "]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://www.googleapis.com/youtube/v3/search?part=snippet&channelId=UCzdsBMcTdToWM4S72p49Dew&maxResults=25&order=date&type=video&key=test-key"))
                .andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://www.googleapis.com/youtube/v3/playlistItems?part=snippet&playlistId=list&maxResults=50&key=test-key"))
                .andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));

        assertEquals(1, service.getChannelVideosCached("first", 1).size());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(ResponseStatusException.class,
                () -> service.getChannelVideosCached("other", 25)).getStatusCode());
        assertEquals(2, service.getChannelVideosCached("first", 25).size());
        service.getChannelVideosCached("UCzdsBMcTdToWM4S72p49Dew", 25);
        service.getPlaylistItemsCached("list", 1);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(ResponseStatusException.class,
                () -> service.getPlaylistItemsCached("another-list", 1)).getStatusCode());
        server.verify();
    }

    @Test
    void overlappingChannelPagesOnlyFetchMissingThumbnails() {
        RestTemplate template = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(template).build();
        YouTubeService service = new YouTubeService(template, "test-key", new YouTubeLookupBudget(8, 60));
        server.expect(requestTo("https://www.googleapis.com/youtube/v3/channels?part=snippet&id=one&key=test-key"))
                .andRespond(withSuccess("{\"items\":[{\"id\":\"one\",\"snippet\":{\"thumbnails\":{\"default\":{\"url\":\"first\"}}}}]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://www.googleapis.com/youtube/v3/channels?part=snippet&id=two&key=test-key"))
                .andRespond(withSuccess("{\"items\":[{\"id\":\"two\",\"snippet\":{\"thumbnails\":{\"default\":{\"url\":\"second\"}}}}]}", MediaType.APPLICATION_JSON));

        service.getChannelThumbnailsBatch(List.of("one"));
        assertEquals(2, service.getChannelThumbnailsBatch(List.of("one", "two")).size());
        assertEquals("first", service.getChannelThumbnailCached("one"));
        server.verify();
    }

    @Test
    void concurrentVideoRequestsShareOneExternalCall() throws Exception {
        RestTemplate template = mock(RestTemplate.class);
        YouTubeSearchResponse response = new YouTubeSearchResponse();
        response.setItems(List.of());
        CountDownLatch requested = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(template.getForObject(anyString(), eq(YouTubeSearchResponse.class))).thenAnswer(invocation -> {
            requested.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return response;
        });
        YouTubeService service = new YouTubeService(template, "test-key", new YouTubeLookupBudget(8, 60));
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<CompletableFuture<Void>> requests = new ArrayList<>();
            for (int index = 0; index < 8; index++) {
                requests.add(CompletableFuture.runAsync(() -> service.getChannelVideosCached("channel", 25), executor));
            }
            assertTrue(requested.await(5, TimeUnit.SECONDS));
            release.countDown();
            CompletableFuture.allOf(requests.toArray(new CompletableFuture<?>[0])).get(5, TimeUnit.SECONDS);
            verify(template, times(1)).getForObject(anyString(), eq(YouTubeSearchResponse.class));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void distinctVideoRequestsCannotGrowCacheBeyondItsLimit() {
        RestTemplate template = mock(RestTemplate.class);
        YouTubeSearchResponse response = new YouTubeSearchResponse();
        response.setItems(List.of());
        when(template.getForObject(anyString(), eq(YouTubeSearchResponse.class))).thenReturn(response);
        YouTubeService service = new YouTubeService(template, "test-key", new YouTubeLookupBudget(500, 60));
        for (int index = 0; index < 500; index++) {
            service.getChannelVideosCached("channel-" + index, 25);
        }
        Cache<?, ?> cache = (Cache<?, ?>) ReflectionTestUtils.getField(service, "channelVideosCache");
        assertNotNull(cache);
        cache.cleanUp();
        assertTrue(cache.estimatedSize() <= 128);
        service.refreshCache();
        assertEquals(0, cache.estimatedSize());
    }
}
