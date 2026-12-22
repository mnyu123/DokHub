package com.DokHub.backend.security;

import com.DokHub.backend.controller.ChzzkAuthController;
import com.DokHub.backend.service.ChzzkTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("test")
@WebMvcTest(ChzzkAuthController.class)
@Import({AdminAuthorizationService.class, RequestRateLimiter.class})
class ChzzkAuthControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean ChzzkTokenService tokens;

    @Test
    void onlyAdminsCanStartLoginOrReadStatus() throws Exception {
        mvc.perform(post("/api/chzzk/auth/start")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/chzzk/auth/status")).andExpect(status().isUnauthorized());
        verifyNoInteractions(tokens);

        when(tokens.createLoginUrl()).thenReturn("https://example.test/login");
        mvc.perform(post("/api/chzzk/auth/start").header("X-Admin-Key", "TEST_ADMIN_KEY"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.loginUrl").value("https://example.test/login"));
    }

    @Test
    void callbackUsesStateAndNeedsBothParameters() throws Exception {
        when(tokens.completeLogin("c", "s")).thenReturn("tester");
        mvc.perform(get("/api/chzzk/auth/callback").param("code", "c")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/chzzk/auth/callback").param("code", "c").param("state", "s"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
    }
}
