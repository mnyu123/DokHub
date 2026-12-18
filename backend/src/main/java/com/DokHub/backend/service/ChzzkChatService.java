package com.DokHub.backend.service;

import com.DokHub.backend.dto.ChatHistoryItem;
import com.DokHub.backend.entity.ChatMessageEntity;
import com.DokHub.backend.repository.ChatMessageRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.socket.client.IO;
import io.socket.client.Socket;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class ChzzkChatService {

    private static final String CHANNEL_ID = "b68af124ae2f1743a1dcbf5e2ab41e0b";
    private static final String SESSIONS = "https://openapi.chzzk.naver.com/open/v1/sessions";
    private static final int MAX_HISTORY = 100;
    private final ChatMessageRepository chatMessageRepository;
    private final RestTemplate restTemplate;
    private final ObjectMapper json;
    private final List<ChatHistoryItem> inMemoryHistory = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    @Value("${chzzk.chat.access-token:}")
    private String accessToken;
    @Value("${chzzk.chat.enabled:true}")
    private boolean chatEnabled;

    private boolean liveRequested;
    private boolean stopped;
    private long generation;
    private ScheduledFuture<?> reconnectTask;
    private ScheduledFuture<?> handshakeTimeout;
    private volatile Socket socket;
    private volatile boolean subscribed;
    private boolean subscribing;

    public ChzzkChatService(ChatMessageRepository repository, RestTemplate restTemplate, ObjectMapper json) {
        this.chatMessageRepository = repository;
        this.restTemplate = restTemplate;
        this.json = json;
    }

    public synchronized void updateChatConnection(boolean currentlyLive) {
        liveRequested = currentlyLive && chatEnabled && accessToken != null && !accessToken.isBlank() && !stopped;
        if (!liveRequested) {
            closeSession();
        } else {
            scheduleConnection(0);
        }
    }

    private synchronized void scheduleConnection(int delaySeconds) {
        if (liveRequested && socket == null && reconnectTask == null) {
            long attempt = ++generation;
            reconnectTask = scheduler.schedule(() -> connect(attempt), delaySeconds, TimeUnit.SECONDS);
        }
    }

    private HttpEntity<Void> authorization() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken.trim());
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(headers);
    }

    private void connect(long attempt) {
        try {
            JsonNode response = restTemplate.exchange(SESSIONS + "/auth", HttpMethod.GET,
                    authorization(), JsonNode.class).getBody();
            URI uri = URI.create(response.path("content").path("url").asText());
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null
                    || !uri.getHost().endsWith(".naver.com") || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("Invalid session URL");
            }
            synchronized (this) {
                if (attempt != generation || !liveRequested || socket != null || reconnectTask == null) return;
                reconnectTask = null;
                Socket current = createSocket(uri);
                socket = current;
                current.on("SYSTEM", args -> handleSystem(current, readEvent(args)));
                current.on("CHAT", args -> handleChat(current, args));
                current.on(Socket.EVENT_DISCONNECT, args -> fail(current, false));
                current.on(Socket.EVENT_CONNECT_ERROR, args -> fail(current, false));
                current.on(Socket.EVENT_CONNECT_TIMEOUT, args -> fail(current, false));
                current.on(Socket.EVENT_ERROR, args -> fail(current, false));
                handshakeTimeout = scheduler.schedule(() -> fail(current, false), 25, TimeUnit.SECONDS);
                current.connect();
            }
        } catch (RuntimeException exception) {
            synchronized (this) {
                if (attempt == generation) fail(socket, authorizationFailed(exception));
            }
        }
    }

    Socket createSocket(URI uri) {
        IO.Options options = new IO.Options();
        options.forceNew = true;
        options.reconnection = false;
        options.transports = new String[]{"websocket"};
        options.timeout = 5000;
        return IO.socket(uri, options);
    }

    private JsonNode readEvent(Object[] args) {
        if (args.length > 0 && args[0] != null) {
            try {
                return json.readTree(args[0].toString());
            } catch (JsonProcessingException ignored) {
                log.debug("[DOKHUB] Invalid chat event");
            }
        }
        return json.createObjectNode();
    }

    private synchronized void handleSystem(Socket current, JsonNode event) {
        if (socket != current) return;
        JsonNode data = event.path("data");
        switch (event.path("type").asText()) {
            case "connected" -> {
                String key = data.path("sessionKey").asText();
                if (!subscribing && !subscribed && !key.isBlank()) {
                    subscribing = true;
                    scheduler.execute(() -> subscribe(current, key));
                }
            }
            case "subscribed" -> {
                if (!"CHAT".equals(data.path("eventType").asText())) return;
                if (!CHANNEL_ID.equals(data.path("channelId").asText())) {
                    fail(current, true);
                    return;
                }
                subscribed = true;
                handshakeTimeout.cancel(false);
            }
            case "revoked" -> fail(current, true);
            case "unsubscribed" -> fail(current, false);
            default -> { }
        }
    }

    private void subscribe(Socket current, String key) {
        if (current != socket) return;
        try {
            URI uri = UriComponentsBuilder.fromUriString(SESSIONS + "/events/subscribe/chat")
                    .queryParam("sessionKey", "{key}").encode().buildAndExpand(key).toUri();
            restTemplate.exchange(uri, HttpMethod.POST, authorization(), Void.class);
        } catch (RuntimeException exception) {
            fail(current, authorizationFailed(exception));
        }
    }

    private void handleChat(Socket current, Object[] args) {
        if (current != socket || !subscribed) return;
        JsonNode event = readEvent(args);
        if (!CHANNEL_ID.equals(event.path("channelId").asText())
                || !CHANNEL_ID.equals(event.path("senderChannelId").asText())) return;
        String content = event.path("content").asText("").strip();
        if (content.isEmpty()) return;
        if (content.length() > 500) content = content.substring(0, 500);
        saveMessage(ChatHistoryItem.fromChat(content, event));
    }

    private boolean authorizationFailed(RuntimeException exception) {
        return exception instanceof HttpClientErrorException error
                && (error.getStatusCode().value() == 401 || error.getStatusCode().value() == 403);
    }

    private synchronized void fail(Socket current, boolean denied) {
        if (current != socket || !liveRequested) return;
        closeSession();
        if (denied) {
            stopped = true;
            liveRequested = false;
            log.warn("[DOKHUB] Check chat token, channel and permissions");
        } else {
            scheduleConnection(30);
        }
    }

    private void closeSession() {
        generation++;
        if (reconnectTask != null) reconnectTask.cancel(false);
        if (handshakeTimeout != null) handshakeTimeout.cancel(false);
        reconnectTask = null;
        handshakeTimeout = null;
        Socket old = socket;
        socket = null;
        subscribing = false;
        subscribed = false;
        if (old != null) {
            old.off();
            old.disconnect();
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        stopped = true;
        updateChatConnection(false);
        scheduler.shutdownNow();
    }

    private void saveMessage(ChatHistoryItem item) {
        inMemoryHistory.add(item);
        while (inMemoryHistory.size() > MAX_HISTORY) {
            inMemoryHistory.remove(0);
        }

        try {
            ChatMessageEntity entity = new ChatMessageEntity();
            entity.setContent(item.content());
            entity.setEmojis(item.serializeEmojis());
            entity.setMessageTime(System.currentTimeMillis());
            entity.setSenderChannelId(CHANNEL_ID);
            chatMessageRepository.save(entity);
        } catch (RuntimeException exception) {
            log.error("[DOKHUB] 채팅 메시지 DB 저장 실패", exception);
        }
    }

    public List<ChatHistoryItem> getChatHistory() {
        try {
            List<ChatHistoryItem> result = new ArrayList<>(chatMessageRepository.findTop100ByOrderByMessageTimeDesc().stream()
                    .filter(row -> row.getContent() != null && !row.getContent().isBlank())
                    .map(row -> ChatHistoryItem.fromStorage(row.getContent(), row.getEmojis()))
                    .toList());
            Collections.reverse(result);
            return result;
        } catch (RuntimeException exception) {
            log.warn("[DOKHUB] 채팅 DB 조회 실패, 메모리 기록을 반환합니다.", exception);
            return List.copyOf(inMemoryHistory);
        }
    }
}
