package com.eypasoft.euframe.forum.adapter.out.search;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumSearchIndexLoader;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumTopicAdapter;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.out.ForumSearchPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.meilisearch.MeilisearchClient;
import com.eypasoft.euframe.meilisearch.MeilisearchConfig;
import com.eypasoft.euframe.testsupport.MeilisearchIntegrationServer;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 基于真实 PostgreSQL 19 + 真实 Meilisearch 1.60 容器的论坛主题检索、受限正文合并召回及停用版块门禁集成测试。
 */
class MeilisearchForumRealContainerIntegrationTest {
    private static final long BOARD_ID = 9_590_001L;
    private static final long AUTHOR_ID = 9_590_101L;
    private static final long VIEWER_ID = 9_590_102L;
    private static final long PUBLIC_TOPIC = 9_590_201L;
    private static final long REPLY_RESTRICTED_TOPIC = 9_590_202L;

    private JdbcTemplate jdbc;
    private MeilisearchClient client;
    private String indexPrefix;
    private MeilisearchForumSearchAdapter adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var named = new NamedParameterJdbcTemplate(dataSource);
        cleanup();

        jdbc.update("""
                INSERT INTO identity.user_account (id, username, nickname, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, 'meili-forum-author', '论坛作者', 'test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0),
                       (?, 'meili-forum-viewer', '普通读者', 'test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, AUTHOR_ID, VIEWER_ID);
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, description, sort, status, view_access, post_access)
                VALUES (?, 'meili-test-board', '同人交流版', '测试版块', 1, 'ACTIVE', 'PUBLIC', 'SIGNIN')
                """, BOARD_ID);
        jdbc.update("""
                INSERT INTO forum.topic (id, board_id, author_id, title, content_html, search_text,
                                         status, view_access, published_at, last_reply_at, created_at, updated_at)
                VALUES (?, ?, ?, '暮光闪闪同人音乐创作心得', '<p>分享编曲技巧</p>', '分享编曲技巧',
                        'PUBLISHED', 'PUBLIC', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
                       (?, ?, ?, '受限资源分享帖', '<p>仅回复可见编曲技巧与机密词条九霄云外</p>', '仅回复可见编曲技巧与机密词条九霄云外',
                        'PUBLISHED', 'REPLY', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, PUBLIC_TOPIC, BOARD_ID, AUTHOR_ID, REPLY_RESTRICTED_TOPIC, BOARD_ID, AUTHOR_ID);

        var fallback = new JdbcForumTopicAdapter(named, new JsoupForumContentSanitizer());
        var loader = new JdbcForumSearchIndexLoader(named);
        indexPrefix = "euframe_forum_it_" + System.nanoTime() + "_";
        client = new MeilisearchClient(new MeilisearchConfig(
                true,
                MeilisearchIntegrationServer.baseUrl(),
                MeilisearchIntegrationServer.MASTER_KEY,
                indexPrefix,
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(15),
                Duration.ofSeconds(5)
        ));
        adapter = new MeilisearchForumSearchAdapter(fallback, loader, Optional.of(client));
        adapter.synchronize(true, 1L, Map.of(
                "紫悦", List.of("暮光闪闪"),
                "暮光闪闪", List.of("紫悦")
        ));
    }

    @AfterEach
    void tearDown() {
        if (client != null && indexPrefix != null) {
            try {
                long task = client.deleteIndex(indexPrefix + "forum_topics");
                if (task >= 0) client.waitForTask(task, Duration.ofSeconds(5));
            } catch (Exception ignored) {
                // 测试清理忽略容器瞬态错误
            }
            client.close();
        }
        cleanup();
    }

    @Test
    void recallsViaSynonymsMergesAuthorizedRestrictedBodiesAndBlocksDeactivatedBoardsImmediately() {
        assertThat(client.ensureIndex(indexPrefix + "forum_topics", "id")).isEqualTo(-1L);
        // 1. 共享同义词生效：搜「紫悦」召回标题为「暮光闪闪同人音乐创作心得」的帖子
        ForumSearchPort.SearchSlice synonymSlice =
                adapter.search("紫悦", new PageWindow(0, 20), ForumSearchViewer.anonymous());
        assertThat(synonymSlice.items()).extracting(TopicRecord::id).containsExactly(PUBLIC_TOPIC);

        // 2. 回复可见帖的正文绝不进入外部公开索引：游客与未回复用户搜受限正文词均不可见
        assertThat(adapter.search("九霄云外", new PageWindow(0, 20), ForumSearchViewer.anonymous()).items()).isEmpty();
        assertThat(adapter.search("九霄云外", new PageWindow(0, 20),
                ForumSearchViewer.ofAccount(VIEWER_ID, "USER")).items()).isEmpty();

        // 3. 即使已有公开帖同时命中「编曲技巧」，作者本人搜「编曲技巧」仍能完整看到公开帖与自己的受限正文帖
        assertThat(adapter.search("编曲技巧", new PageWindow(0, 20),
                ForumSearchViewer.ofAccount(AUTHOR_ID, "USER")).items())
                .extracting(TopicRecord::id)
                .containsExactlyInAnyOrder(PUBLIC_TOPIC, REPLY_RESTRICTED_TOPIC);

        // 4. 版块停用后，即使后台增量同步尚未跑完，数据库终审也立即对游客和普通读者拦截停用版块帖子且 totalElements 归零
        jdbc.update("UPDATE forum.board SET status = 'HIDDEN' WHERE id = ?", BOARD_ID);
        ForumSearchPort.SearchSlice beforeSync =
                adapter.search("紫悦", new PageWindow(0, 20), ForumSearchViewer.anonymous());
        assertThat(beforeSync.items()).isEmpty();
        assertThat(beforeSync.totalElements()).isZero();

        // 5. 触发器脏队列消费后，外部索引中的停用版块帖子亦被彻底清理
        adapter.synchronize(false, 1L, Map.of("紫悦", List.of("暮光闪闪"), "暮光闪闪", List.of("紫悦")));
        ForumSearchPort.SearchSlice afterSync =
                adapter.search("编曲技巧", new PageWindow(0, 20), ForumSearchViewer.ofAccount(VIEWER_ID, "USER"));
        assertThat(afterSync.items()).isEmpty();
        assertThat(afterSync.totalElements()).isZero();
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM forum.topic WHERE board_id = ?", BOARD_ID);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", BOARD_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, VIEWER_ID);
    }
}
