package com.DokHub.backend.controller;

import com.DokHub.backend.dto.VideoInfoDto;
import com.DokHub.backend.security.RequestRateLimiter;
import com.DokHub.backend.service.YouTubeService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/channel-videos")
public class ChannelVideoController {

    private final YouTubeService youTubeService;
    private final RequestRateLimiter limiter;

    public ChannelVideoController(YouTubeService youTubeService, RequestRateLimiter limiter) {
        this.youTubeService = youTubeService;
        this.limiter = limiter;
    }

    @GetMapping("/{channelId}")
    public List<VideoInfoDto> getChannelVideos(
            @PathVariable String channelId,
            @RequestParam(defaultValue = "25") int maxResults,
            HttpServletRequest request
    ) {
        limiter.requirePerMinute("channel-videos:" + request.getRemoteAddr(), 30);
        if (!channelId.matches("UC[A-Za-z0-9_-]{22}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        int clamped = Math.max(1, Math.min(maxResults, 25));
        return youTubeService.getChannelVideosCached(channelId, clamped);
    }
}
