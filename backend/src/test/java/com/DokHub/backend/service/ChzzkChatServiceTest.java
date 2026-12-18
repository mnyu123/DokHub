package com.DokHub.backend.service;

import com.DokHub.backend.entity.ChatMessageEntity;
import com.DokHub.backend.repository.ChatMessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class ChzzkChatServiceTest {
    private static final String API = "https://openapi.chzzk.naver.com/open/v1/sessions";
    private static final String CHANNEL = "b68af124ae2f1743a1dcbf5e2ab41e0b";
    private final ChatMessageRepository repository = mock(ChatMessageRepository.class);
    private final Socket socket = mock(Socket.class);
    private final Map<String, Emitter.Listener> listeners = new ConcurrentHashMap<>();
    private final ObjectMapper json = new ObjectMapper();
    private final RestTemplate http = new RestTemplate();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(http).build();
    private final ChzzkChatService service = spy(new ChzzkChatService(repository, http, json));

    @BeforeEach
    void configure() {
        ReflectionTestUtils.setField(service, "chatEnabled", true);
        ReflectionTestUtils.setField(service, "accessToken", "test");
        doReturn(socket).when(service).createSocket(any(URI.class));
        doAnswer(call -> {
            listeners.put(call.getArgument(0), call.getArgument(1));
            return socket;
        }).when(socket).on(anyString(), any(Emitter.Listener.class));
    }

    @AfterEach
    void close() {
        service.shutdown();
    }

    private void expectSession() {
        server.expect(requestTo(API + "/auth")).andExpect(header("Authorization", "Bearer test"))
                .andRespond(withSuccess("""
                    {"content":{"url":"https://ssio08.nchat.naver.com:443?auth=test"}}
                    """, MediaType.APPLICATION_JSON));
    }

    @Test
    void subscribesOnceAndStoresOnlyTheBroadcastersOwnEvent() throws Exception {
        expectSession();
        server.expect(requestTo(API + "/events/subscribe/chat?sessionKey=test"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Bearer test"))
                .andRespond(withSuccess());
        service.updateChatConnection(true);
        verify(socket, timeout(3000)).connect();
        for (int i = 0; i < 2; i++) {
            listeners.get("SYSTEM").call(json.createObjectNode().put("type", "connected")
                    .set("data", json.createObjectNode().put("sessionKey", "test")).toString());
        }
        server.verify(java.time.Duration.ofSeconds(3));
        listeners.get("SYSTEM").call(json.writeValueAsString(Map.of("type", "subscribed",
                "data", Map.of("eventType", "CHAT", "channelId", CHANNEL))));
        String url = "https://ssl.pstatic.net/emoji.png";
        for (String sender : new String[]{"viewer", CHANNEL}) {
            listeners.get("CHAT").call(json.writeValueAsString(Map.of("channelId", CHANNEL,
                    "senderChannelId", sender, "content", "{:example:}", "emojis", Map.of("example", url))));
        }
        ArgumentCaptor<ChatMessageEntity> saved = ArgumentCaptor.forClass(ChatMessageEntity.class);
        verify(repository).save(saved.capture());
        assertEquals(url, json.readTree(saved.getValue().getEmojis()).path("example").asText());
        listeners.get("SYSTEM").call("{\"type\":\"revoked\"}");
        verify(socket).off();
        verify(socket).disconnect();
        assertNull(ReflectionTestUtils.getField(service, "reconnectTask"));
    }

    @Test
    void disconnectRetriesOnceAndOfflineCancelsRetry() {
        expectSession();
        service.updateChatConnection(true);
        verify(socket, timeout(3000)).connect();
        listeners.get(Socket.EVENT_DISCONNECT).call();
        ScheduledFuture<?> retry = (ScheduledFuture<?>) ReflectionTestUtils.getField(service, "reconnectTask");
        assertNotNull(retry);
        listeners.get(Socket.EVENT_DISCONNECT).call();
        service.updateChatConnection(true);
        assertSame(retry, ReflectionTestUtils.getField(service, "reconnectTask"));
        service.updateChatConnection(false);
        assertTrue(retry.isCancelled());
        verify(socket).disconnect();
    }

    @Test
    void missingTokenDoesNotStartChat() {
        ReflectionTestUtils.setField(service, "accessToken", "");
        service.updateChatConnection(true);
        assertNull(ReflectionTestUtils.getField(service, "reconnectTask"));
        verifyNoInteractions(socket);
    }
}
