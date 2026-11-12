package com.eypasoft.euframe.message.danmaku.application;

import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuPayload;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import com.eypasoft.euframe.message.danmaku.adapter.out.persistence.JdbcVideoEpisodeDanmakuAdapter;
import com.eypasoft.euframe.message.danmaku.adapter.out.realtime.VideoEpisodeDanmakuOutboxAdapter;
import com.eypasoft.euframe.message.danmaku.application.command.CreateVideoEpisodeDanmakuCommand;
import com.eypasoft.euframe.message.danmaku.application.port.out.VideoEpisodeDanmakuEventPort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JdbcVideoEpisodeDanmakuIntegrationTest {

    private static final long USER_ID = 9_300_000L;
    private static final long BANNED_USER_ID = 9_300_002L;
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
        service = proxied(new VideoEpisodeDanmakuOutboxAdapter(new RealtimeOutboxService(namedJdbc, new ObjectMapper())));
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, created_at, updated_at, username,
                    password, role, status, version, token_version
                ) VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, 'integration-test', 'USER', 1, 0, 0)
                """, USER_ID, "__danmaku_integration__");
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, created_at, updated_at, username,
                    password, role, status, version, token_version
                ) VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, 'integration-test', 'USER', 1, 0, 0)
                """, BANNED_USER_ID, "__danmaku_integration_banned__");
        jdbc.update("""
                INSERT INTO content.media_asset (
                    id, owner_id, storage_location_code, bucket_name, storage_key, media_kind,
                    mime_type, byte_size, sha256, status
                ) VALUES (?, ?, 'local', '', 'integration/video.mp4', 'VIDEO', 'video/mp4', 10, ?, 'READY')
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

        var saved = service.save(EPISODE_ID, USER_ID, payload.toCommand());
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
        CreateVideoEpisodeDanmakuCommand first = payload("first", 1.0);
        CreateVideoEpisodeDanmakuCommand second = payload("second", 2.0);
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

    private static CreateVideoEpisodeDanmakuCommand payload(String text, double time) {
        return new CreateVideoEpisodeDanmakuCommand(text, time, "#FFFFFF", 0);
    }

    @Test
    void eventFailureRollsBackTheDanmakuAndAlreadyEnqueuedEvent() {
        var named = new NamedParameterJdbcTemplate(jdbc);
        var outbox = new VideoEpisodeDanmakuOutboxAdapter(new RealtimeOutboxService(named, new ObjectMapper()));
        service = proxied((episode, view) -> {
            outbox.created(episode, view);
            throw new IllegalStateException("Event processing failed");
        });
        assertThrows(IllegalStateException.class, () -> service.save(EPISODE_ID, USER_ID, payload("rollback", 1)));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM message.danmaku WHERE episode_id = ?", Long.class, EPISODE_ID));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM message.outbox_event WHERE aggregate_type='DANMAKU' "
                + "AND payload->>'episodeId'=?", Long.class, Long.toString(EPISODE_ID)));
    }

    private VideoEpisodeDanmakuService proxied(VideoEpisodeDanmakuEventPort events) {
        var target = new VideoEpisodeDanmakuService(new JdbcVideoEpisodeDanmakuAdapter(new NamedParameterJdbcTemplate(jdbc)), events);
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(jdbc.getDataSource()),
                new AnnotationTransactionAttributeSource()));
        return (VideoEpisodeDanmakuService) proxy.getProxy();
    }

    @Test
    void timelineWindowHasInclusiveStartExclusiveEndAndItsOwnCursor() {
        service.save(EPISODE_ID, USER_ID, payload("before", 119.999));
        service.save(EPISODE_ID, USER_ID, payload("start", 120));
        service.save(EPISODE_ID, USER_ID, payload("middle", 150));
        service.save(EPISODE_ID, USER_ID, payload("end", 240));
        var first = service.historyWindow(EPISODE_ID, null, 1, 120000, 240000);
        assertEquals("start", first.items().getFirst().text());
        var second = service.historyWindow(EPISODE_ID, first.nextCursor(), 1, 120000, 240000);
        assertEquals("middle", second.items().getFirst().text());
        assertEquals(false, second.hasMore());
    }

    /** 封禁账号发过的弹幕不再放出来，翻页也不会因为跳过它们而少一页；解封后回来。 */
    @Test
    void leavesOutDanmakuOfBannedAccountsUntilUnbanned() {
        service.save(EPISODE_ID, USER_ID, payload("kept", 1.0));
        service.save(EPISODE_ID, BANNED_USER_ID, payload("spam", 2.0));
        service.save(EPISODE_ID, USER_ID, payload("after", 3.0));
        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", BANNED_USER_ID);

        var first = service.historyPage(EPISODE_ID, null, 1);
        var second = service.historyPage(EPISODE_ID, first.nextCursor(), 1);
        assertEquals("kept", first.items().getFirst().text());
        assertEquals("after", second.items().getFirst().text());
        assertEquals(false, second.hasMore());

        jdbc.update("UPDATE identity.user_account SET status = 1 WHERE id = ?", BANNED_USER_ID);
        assertEquals(3, service.historyPage(EPISODE_ID, null, 10).items().size());
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM message.outbox_event WHERE aggregate_type = 'DANMAKU' AND aggregate_id IN " +
                "(SELECT message_id::text FROM message.danmaku WHERE episode_id = ?)", EPISODE_ID);
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id = ?", ASSET_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", USER_ID, BANNED_USER_ID);
    }
}
