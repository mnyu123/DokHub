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
@RequestMapping("/api/playlist")
public class PlaylistController {

    private final YouTubeService youTubeService;
    private final RequestRateLimiter limiter;

    public PlaylistController(YouTubeService youTubeService, RequestRateLimiter limiter) {
        this.youTubeService = youTubeService;
        this.limiter = limiter;
    }

    @GetMapping("/{playlistId}")
    public List<VideoInfoDto> getPlaylistItems(
            @PathVariable String playlistId,
            @RequestParam(defaultValue = "25") int maxResults,
            HttpServletRequest request
    ) {
        limiter.requirePerMinute("playlist:" + request.getRemoteAddr(), 30);
        if (!playlistId.matches("[A-Za-z0-9_-]{2,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        int clamped = Math.max(1, Math.min(maxResults, 50));
        return youTubeService.getPlaylistItemsCached(playlistId, clamped);
    }
}
