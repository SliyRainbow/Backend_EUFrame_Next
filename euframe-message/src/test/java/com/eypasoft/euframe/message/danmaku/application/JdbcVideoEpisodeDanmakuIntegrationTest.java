package com.eypasoft.euframe.message.danmaku.application;

import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuPayload;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JdbcVideoEpisodeDanmakuIntegrationTest {

    private static final long USER_ID = 9_300_000L;
    private static final long ARTICLE_ID = 9_300_001L;
    private static final long ASSET_ID = 9_310_001L;
    private static final long EPISODE_ID = 9_320_001L;
    private JdbcTemplate jdbc;
    private VideoEpisodeDanmakuService service;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        service = new VideoEpisodeDanmakuService(namedJdbc, new RealtimeOutboxService(namedJdbc, new ObjectMapper()));
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, created_at, updated_at, username,
                    password, role, status, version, token_version
                ) VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, 'integration-test', 'USER', 1, 0, 0)
                """, USER_ID, "__danmaku_integration__");
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_provider, bucket_name, storage_key, media_kind,
                    mime_type, byte_size, sha256, status
                ) VALUES (?, ?, 'LOCAL', '', 'integration/video.mp4', 'VIDEO', 'video/mp4', 10, ?, 'READY')
                """, ASSET_ID, USER_ID, "f".repeat(64));
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, published_at
                ) VALUES (?, ?, 'VIDEO', 'PUBLISHED', 'PUBLIC', 'Danmaku integration', '', CURRENT_TIMESTAMP)
                """, ARTICLE_ID, USER_ID);
        jdbc.update("INSERT INTO content.video_article (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("""
                INSERT INTO content.video_episode (id, article_id, title, position, video_asset_id)
                VALUES (?, ?, 'Episode', 0, ?)
                """, EPISODE_ID, ARTICLE_ID, ASSET_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void persistsAndReloadsEpisodeScopedHistory() {
        VideoEpisodeDanmakuPayload payload = new VideoEpisodeDanmakuPayload();
        payload.setText("<hello>");
        payload.setTime(1.25);
        payload.setColor("#f0a");
        payload.setMode(1);

        var saved = service.save(EPISODE_ID, USER_ID, payload);
        var history = service.historyPage(EPISODE_ID, null, 1);

        assertEquals(saved.messageId(), history.items().getFirst().messageId());
        assertEquals(Long.toString(EPISODE_ID), history.items().getFirst().episodeId());
        assertEquals(1.25, history.items().getFirst().time());
        assertEquals("#FF00AA", history.items().getFirst().color());
        assertEquals("&lt;hello&gt;", history.items().getFirst().text());
        assertEquals(false, history.hasMore());
    }

    @Test
    void readsHistoryWithStableTimelineCursor() {
        VideoEpisodeDanmakuPayload first = payload("first", 1.0);
        VideoEpisodeDanmakuPayload second = payload("second", 2.0);
        service.save(EPISODE_ID, USER_ID, first);
        service.save(EPISODE_ID, USER_ID, second);

        var firstPage = service.historyPage(EPISODE_ID, null, 1);
        assertEquals(1, firstPage.items().size());
        assertEquals("first", firstPage.items().getFirst().text());
        assertEquals(true, firstPage.hasMore());

        var secondPage = service.historyPage(EPISODE_ID, firstPage.nextCursor(), 1);
        assertEquals(1, secondPage.items().size());
        assertEquals("second", secondPage.items().getFirst().text());
        assertEquals(false, secondPage.hasMore());
    }

    private static VideoEpisodeDanmakuPayload payload(String text, double time) {
        VideoEpisodeDanmakuPayload payload = new VideoEpisodeDanmakuPayload();
        payload.setText(text);
        payload.setTime(time);
        payload.setColor("#FFFFFF");
        payload.setMode(0);
        return payload;
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM message.outbox_event WHERE aggregate_type = 'DANMAKU' AND aggregate_id IN " +
                "(SELECT message_id::text FROM message.danmaku WHERE episode_id = ?)", EPISODE_ID);
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id = ?", ASSET_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }
}
