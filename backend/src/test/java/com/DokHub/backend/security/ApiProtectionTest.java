package com.DokHub.backend.security;

import com.DokHub.backend.controller.ChannelController;
import com.DokHub.backend.controller.ChannelVideoController;
import com.DokHub.backend.controller.DecoyController;
import com.DokHub.backend.controller.PlaylistController;
import com.DokHub.backend.service.ChannelService;
import com.DokHub.backend.service.YouTubeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("test")
@WebMvcTest({ChannelController.class, ChannelVideoController.class, PlaylistController.class, DecoyController.class})
@Import({AdminAuthorizationService.class, RequestRateLimiter.class})
class ApiProtectionTest {
    private static final String REPLAY = "/api/channel-videos/UCzdsBMcTdToWM4S72p49Dew";
    @Autowired MockMvc mvc;
    @MockitoBean ChannelService channels;
    @MockitoBean YouTubeService youtube;

    @Test
    void allCacheActionsAuthenticateBeforeParsingAndShareTheSameFailureLimit() throws Exception {
        mvc.perform(post("/api/channels/refreshCache").header("X-Admin-Key", "TEST_ADMIN_KEY"))
                .andExpect(status().isOk());
        verify(channels).forceRefreshAllCache();
        mvc.perform(post("/api/channels/clearThumbnailsCache").contentType(MediaType.APPLICATION_JSON)
                .content("invalid json")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/channels/clearRecentVideosCache/id")).andExpect(status().isUnauthorized());
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/api/channels/refreshCache").header("X-Admin-Key", "wrong"))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/channels/refreshCache")).andExpect(status().isTooManyRequests());
        verifyNoMoreInteractions(channels);
        mvc.perform(get("/api/channels/clip")).andExpect(status().isOk());
    }

    @Test
    void decoyIsNotAnAdminOperation() throws Exception {
        mvc.perform(get("/api/admin/login")).andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().string(""));
        mvc.perform(post("/api/admin/login")).andExpect(status().isNotFound());
        verifyNoInteractions(channels, youtube);
    }

    @Test
    void rejectsMalformedIdsBeforeLookup() throws Exception {
        mvc.perform(get("/api/channel-videos/invalid")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/playlist/bad&id")).andExpect(status().isBadRequest());
        verifyNoInteractions(youtube);
    }

    @Test
    void publicLimitsAreSeparatePerRouteAndClient() throws Exception {
        for (String path : new String[]{REPLAY, "/api/playlist/PL_example"}) {
            for (int i = 0; i < 30; i++) {
                mvc.perform(get(path).with(request -> {
                    request.setRemoteAddr("192.0.2.1");
                    return request;
                })).andExpect(status().isOk());
            }
            mvc.perform(get(path).with(request -> {
                request.setRemoteAddr("192.0.2.1");
                return request;
            })).andExpect(status().isTooManyRequests());
            mvc.perform(get(path)).andExpect(status().isOk());
        }
    }
}
