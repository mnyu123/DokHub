package com.DokHub.backend.service;

import com.DokHub.backend.dto.ChatHistoryItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ChatHistoryItemTest {
    @Test
    void readsOnlyTheCurrentMessagesUrls() throws Exception {
        String text = "{:cake:}";
        ObjectMapper json = new ObjectMapper();
        Map<String, String> images = Map.of("cake", "https://ssl.pstatic.net/cake.png");
        String extras = json.writeValueAsString(Map.of("emojis", json.writeValueAsString(images)));
        String raw = json.writeValueAsString(Map.of("extras", extras));
        assertEquals(images, ChatHistoryItem.fromChat(text, raw).emojis());
        assertEquals(images, ChatHistoryItem.fromChat(text, json.writeValueAsString(Map.of("emojis", images))).emojis());
        for (String missing : new String[]{null, "{}", "{\"extras\":\"broken\"}", "{\"extras\":{\"emojis\":null}}"}) {
            assertEquals(new ChatHistoryItem(text, Map.of()), ChatHistoryItem.fromChat(text, missing));
        }
    }

    @Test
    void restoresOnlyReferencedTrustedEmojis() throws Exception {
        String text = "hello {:dogcakeWoo:}{:bad:}";
        String url = "https://ssl.pstatic.net/test.png";
        ObjectMapper json = new ObjectMapper();
        Map<String, ?> extras = Map.of("emojis", Map.of("dogcakeWoo", url, "unused", url, "bad", "https://other.invalid/a"));
        for (Object value : new Object[]{extras, json.writeValueAsString(extras)}) {
            ChatHistoryItem item = ChatHistoryItem.fromChat(text, json.writeValueAsString(Map.of("extras", value)));
            assertEquals(Map.of("dogcakeWoo", url), item.emojis());
            assertEquals(item, ChatHistoryItem.fromStorage(text, item.serializeEmojis()));
        }
        assertTrue(ChatHistoryItem.fromChat(text, "bad").emojis().isEmpty());
        assertEquals(text, ChatHistoryItem.fromStorage(text, null).content());
    }
}
