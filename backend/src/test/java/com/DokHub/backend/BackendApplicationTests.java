package com.DokHub.backend;

import com.DokHub.backend.repository.ChannelRepository;
import com.DokHub.backend.repository.VideoClickLogRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class BackendApplicationTests {

    @Test
    @Transactional
    void retentionPreservesMidnightAndLimitsEachBatch(@Autowired JdbcTemplate db,
                                                       @Autowired VideoClickLogRepository clicks) {
        LocalDateTime cutoff = LocalDateTime.of(2026, 10, 1, 0, 0);
        db.update("INSERT INTO video_click_log (video_id,video_title,category,clicked_at) "
                + "SELECT 'a','title','clip',? FROM SYSTEM_RANGE(1,501)", cutoff.minusSeconds(1));
        db.update("INSERT INTO video_click_log (video_id,video_title,category,clicked_at) VALUES ('b','title','clip',?)", cutoff);
        assertEquals(500, clicks.deleteExpiredBatch(cutoff));
        assertEquals(1, clicks.deleteExpiredBatch(cutoff));
        assertEquals(1, clicks.countClicksSince(cutoff));
    }

    @Test
    @Transactional
    void concurrentRefreshCannotOverwriteLatestUpload(@Autowired JdbcTemplate db, @Autowired ChannelRepository channels) {
        db.update("INSERT INTO channels (id,channel_link) VALUES (123,'test')");
        LocalDateTime now = LocalDateTime.now();
        assertEquals(1, channels.fillMissingUpload(123L, now));
        assertEquals(0, channels.fillMissingUpload(123L, now.minusDays(1)));
    }
}
