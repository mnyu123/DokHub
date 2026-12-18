package com.DokHub.backend.dto;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

public record ChatHistoryItem(String content, Map<String, String> emojis) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static ChatHistoryItem fromChat(String content, String rawJson) {
        try {
            JsonNode extras = JSON.readTree(rawJson).path("extras");
            if (extras.isTextual()) {
                extras = JSON.readTree(extras.asText());
            }
            return parse(content, extras.path("emojis"));
        } catch (JsonProcessingException | IllegalArgumentException ignored) {
            return new ChatHistoryItem(content, Map.of());
        }
    }

    public static ChatHistoryItem fromStorage(String content, String emojis) {
        if (emojis != null) {
            try {
                return parse(content, JSON.readTree(emojis));
            } catch (JsonProcessingException ignored) {
                // 이전 메시지는 원문으로 표시합니다.
            }
        }
        return new ChatHistoryItem(content, Map.of());
    }

    private static ChatHistoryItem parse(String content, JsonNode node) {
        Map<String, String> images = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> {
            String code = entry.getKey();
            String url = entry.getValue().asText();
            if (images.size() >= 20 || code.length() > 100 || url.length() > 512
                    || !content.contains("{:" + code + ":}")) {
                return;
            }
            try {
                URI uri = URI.create(url);
                if ("https".equals(uri.getScheme()) && uri.getHost() != null
                        && uri.getHost().endsWith(".pstatic.net") && uri.getUserInfo() == null && uri.getPort() == -1) {
                    images.put(code, url);
                }
            } catch (IllegalArgumentException ignored) {
                // URL이 잘못된 이모티콘은 코드로 남깁니다.
            }
        });
        return new ChatHistoryItem(content, images);
    }

    public String serializeEmojis() {
        return emojis.isEmpty() ? null : JSON.valueToTree(emojis).toString();
    }
}
