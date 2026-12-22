package com.DokHub.backend.controller;

import com.DokHub.backend.security.AdminOnly;
import com.DokHub.backend.security.RequestRateLimiter;
import com.DokHub.backend.service.ChzzkTokenService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

@RestController
@RequestMapping("/api/chzzk/auth")
public class ChzzkAuthController {

    private final ChzzkTokenService chzzkTokenService;
    private final RequestRateLimiter requestRateLimiter;

    public ChzzkAuthController(ChzzkTokenService chzzkTokenService, RequestRateLimiter requestRateLimiter) {
        this.chzzkTokenService = chzzkTokenService;
        this.requestRateLimiter = requestRateLimiter;
    }

    @AdminOnly
    @PostMapping("/start")
    public ResponseEntity<Map<String, String>> start() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("loginUrl", chzzkTokenService.createLoginUrl()));
    }

    @AdminOnly
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(chzzkTokenService.getStatus());
    }

    // 치지직이 브라우저를 되돌려 보내는 주소라 관리자 키 대신 일회용 state로 확인합니다.
    @GetMapping("/callback")
    public ResponseEntity<String> callback(@RequestParam String code, @RequestParam String state,
                                           HttpServletRequest request) {
        if (!requestRateLimiter.allow("chzzk-callback:" + request.getRemoteAddr(), 10, Duration.ofMinutes(1))) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많습니다.");
        }
        String channelName = chzzkTokenService.completeLogin(code, state);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body("치지직 연결이 완료되었습니다: " + channelName + "\n이 창을 닫아도 됩니다.");
    }
}
