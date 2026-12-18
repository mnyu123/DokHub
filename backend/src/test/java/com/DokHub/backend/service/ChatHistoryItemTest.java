package com.DokHub.backend.service;

import com.DokHub.backend.dto.ChatHistoryItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ChatHistoryItemTest {
    @Test
    void restoresOnlyReferencedTrustedEmojis() throws Exception {
        String text = "hello {:dogcakeWoo:}{:bad:}";
        String url = "https://ssl.pstatic.net/test.png";
        ObjectMapper json = new ObjectMapper();
        Map<String, String> emojis = Map.of("dogcakeWoo", url, "unused", url, "bad", "https://other.invalid/a");
        ChatHistoryItem item = ChatHistoryItem.fromChat(text, json.valueToTree(Map.of("emojis", emojis)));
        assertEquals(Map.of("dogcakeWoo", url), item.emojis());
        assertEquals(item, ChatHistoryItem.fromStorage(text, item.serializeEmojis()));
        assertTrue(ChatHistoryItem.fromChat(text, json.createObjectNode()).emojis().isEmpty());
        assertEquals(text, ChatHistoryItem.fromStorage(text, null).content());
    }
}
