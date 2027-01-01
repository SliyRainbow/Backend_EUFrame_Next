package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证论坛搜索受限正文/特权前置探测的拆分语义、全局版主短路与 PostgreSQL 索引执行计划。
 */
class JdbcForumSearchIndexLoaderIntegrationTest {
    private static final long PUBLIC_BOARD_ID = 9_580_001L;
    private static final long VIP_BOARD_ID = 9_580_002L;
    private static final long HIDDEN_BOARD_ID = 9_580_003L;
    private static final long BULK_BOARD_START_ID = 9_580_010L;
    private static final long BULK_BOARD_END_ID = 9_580_019L;

    private static final long AUTHOR_ID = 9_580_101L;
    private static final long STANDARD_VIEWER_ID = 9_580_102L;
    private static final long VIP_VIEWER_ID = 9_580_103L;
    private static final long BOARD_MOD_ID = 9_580_104L;
    private static final long GLOBAL_MOD_ID = 9_580_105L;
    private static final long BULK_AUTHOR_ID = 9_580_106L;

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcForumSearchIndexLoader loader;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        loader = new JdbcForumSearchIndexLoader(new NamedParameterJdbcTemplate(dataSource));
        cleanup();

        seedUser(AUTHOR_ID, "forum-probe-author", "USER");
        seedUser(STANDARD_VIEWER_ID, "forum-probe-viewer", "USER");
        seedUser(VIP_VIEWER_ID, "forum-probe-vip", "VIP");
        seedUser(BOARD_MOD_ID, "forum-probe-bmod", "USER");
        seedUser(GLOBAL_MOD_ID, "forum-probe-gmod", "ADMIN");
        seedUser(BULK_AUTHOR_ID, "forum-probe-bulk", "USER");

        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status, view_access, post_access)
                VALUES (?, 'probe-public-board', '公开探测版块', 1, 'ACTIVE', 'PUBLIC', 'SIGNIN'),
                       (?, 'probe-vip-board', 'VIP探测版块', 2, 'ACTIVE', 'VIP', 'SIGNIN'),
                       (?, 'probe-hidden-board', '隐藏探测版块', 3, 'HIDDEN', 'PUBLIC', 'SIGNIN')
                """, PUBLIC_BOARD_ID, VIP_BOARD_ID, HIDDEN_BOARD_ID);

        jdbc.update("""
                INSERT INTO forum.board_moderator (board_id, user_id, granted_by)
                VALUES (?, ?, ?)
                """, HIDDEN_BOARD_ID, BOARD_MOD_ID, GLOBAL_MOD_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void globalModeratorShortCircuitsWithoutDatabaseQueries() {
        CapturingNamedJdbc capturingJdbc = new CapturingNamedJdbc(dataSource);
        JdbcForumSearchIndexLoader probed = new JdbcForumSearchIndexLoader(capturingJdbc);

        assertFalse(probed.hasPrivilegedOrRestrictedBodyMatch("probe-kw", ForumSearchViewer.anonymous()));
        assertFalse(probed.hasPrivilegedOrRestrictedBodyMatch("   ", ForumSearchViewer.ofAccount(GLOBAL_MOD_ID, "ADMIN")));
        assertTrue(probed.hasPrivilegedOrRestrictedBodyMatch("probe-kw", ForumSearchViewer.ofAccount(GLOBAL_MOD_ID, "ADMIN")));
        assertTrue(probed.hasPrivilegedOrRestrictedBodyMatch("probe-kw", ForumSearchViewer.ofAccount(GLOBAL_MOD_ID, "EDITOR")));
        assertEquals(0, capturingJdbc.queries.size(),
                "Global moderator, anonymous viewer, and blank keyword should not issue any SQL probe");
    }

    @Test
    void detectsRestrictedBodiesAuthorTopicsAndBoardModeratorTopicsAccurately() {
        seedTopic(PUBLIC_BOARD_ID, AUTHOR_ID, "公开帖标题", "publiconlybody9580", "PUBLIC");
        seedTopic(PUBLIC_BOARD_ID, AUTHOR_ID, "登录可见帖", "signinsecretbody9580", "SIGNIN");
        seedTopic(PUBLIC_BOARD_ID, AUTHOR_ID, "VIP可见帖", "vipsecretbody9580", "VIP");
        long replyTopicId = seedTopic(PUBLIC_BOARD_ID, AUTHOR_ID, "回复可见帖", "replysecretbody9580", "REPLY");
        seedTopic(VIP_BOARD_ID, AUTHOR_ID, "VIP版块受限帖", "vipboardsecretbody9580", "SIGNIN");
        seedTopic(HIDDEN_BOARD_ID, AUTHOR_ID, "隐藏版块公开帖", "hiddenboardsecretbody9580", "PUBLIC");
        seedTopic(HIDDEN_BOARD_ID, AUTHOR_ID, "隐藏版块受限帖", "hiddenrestrictedbody9580", "SIGNIN");

        ForumSearchViewer standard = ForumSearchViewer.ofAccount(STANDARD_VIEWER_ID, "USER");
        ForumSearchViewer vip = ForumSearchViewer.ofAccount(VIP_VIEWER_ID, "VIP");
        ForumSearchViewer author = ForumSearchViewer.ofAccount(AUTHOR_ID, "USER");
        ForumSearchViewer boardMod = ForumSearchViewer.ofAccount(BOARD_MOD_ID, "USER");
        ForumSearchViewer globalMod = ForumSearchViewer.ofAccount(GLOBAL_MOD_ID, "ADMIN");

        // Standard user: public topic stays on Meilisearch; accessible restricted bodies trigger fallback
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("publiconlybody9580", standard));
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("signinsecretbody9580", standard));
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("vipsecretbody9580", standard));
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("replysecretbody9580", standard));
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("vipboardsecretbody9580", standard));
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("hiddenboardsecretbody9580", standard));
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("hiddenrestrictedbody9580", standard));

        // After standard user posts a published reply, REPLY-restricted topic becomes discoverable
        jdbc.update("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, content_html, status)
                VALUES (?, ?, 1, '<p>解锁回复</p>', 'PUBLISHED')
                """, replyTopicId, STANDARD_VIEWER_ID);
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("replysecretbody9580", standard));

        // VIP user: sees VIP-restricted topics and restricted topics in VIP boards, but not hidden boards
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("publiconlybody9580", vip));
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("vipsecretbody9580", vip));
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("vipboardsecretbody9580", vip));
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("hiddenboardsecretbody9580", vip));

        // Topic author: matches own topics across public, restricted, and hidden boards
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("publiconlybody9580", author));
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("hiddenboardsecretbody9580", author));
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("hiddenrestrictedbody9580", author));
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("nomatchkeyword9580", author));

        // Board moderator: matches topics in moderated hidden board, does not match unmoderated public board
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("publiconlybody9580", boardMod));
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("hiddenboardsecretbody9580", boardMod));
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("hiddenrestrictedbody9580", boardMod));
        assertFalse(loader.hasPrivilegedOrRestrictedBodyMatch("nomatchkeyword9580", boardMod));

        // Global moderator: always short-circuits to database fallback for non-blank keywords
        assertTrue(loader.hasPrivilegedOrRestrictedBodyMatch("publiconlybody9580", globalMod));
    }

    @Test
    void splitProbesUsePartialRestrictedAuthorAndBoardModeratorIndexes() {
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status, view_access, post_access)
                SELECT b, 'probe-bulk-' || b, '批量测试版块-' || b, (b - ? + 10)::integer, 'ACTIVE', 'PUBLIC', 'SIGNIN'
                  FROM generate_series(?, ?) AS b
                """, BULK_BOARD_START_ID, BULK_BOARD_START_ID, BULK_BOARD_END_ID);

        // 3,000 published PUBLIC topics across 10 boards
        jdbc.update("""
                INSERT INTO forum.topic (
                    board_id, author_id, type, title, content_html, search_text,
                    status, view_access, published_at, last_reply_at, created_at, updated_at
                )
                SELECT b, ?, 'DISCUSSION', '批量公开帖-' || b || '-' || g, '<p>公开正文</p>', '公开正文 ' || g,
                       'PUBLISHED', 'PUBLIC', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                  FROM generate_series(?, ?) AS b
                  CROSS JOIN generate_series(1, 300) AS g
                """, BULK_AUTHOR_ID, BULK_BOARD_START_ID, BULK_BOARD_END_ID);

        // Small slice of restricted published topics (10 out of 3,010)
        jdbc.update("""
                INSERT INTO forum.topic (
                    board_id, author_id, type, title, content_html, search_text,
                    status, view_access, published_at, last_reply_at, created_at, updated_at
                )
                SELECT ?, ?, 'DISCUSSION', '受限帖-' || g, '<p>受限正文</p>', '受限正文 ' || g,
                       'PUBLISHED', 'SIGNIN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                  FROM generate_series(1, 10) AS g
                """, PUBLIC_BOARD_ID, BULK_AUTHOR_ID);

        // Populate board_moderator with enough rows so planner chooses idx_board_moderator_user over a small-table seq scan
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                )
                SELECT 9_581_000 + g, 'forum-probe-bmod-' || g, 'integration-test', 'USER', 1,
                       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0
                  FROM generate_series(1, 2000) AS g
                """);
        jdbc.update("""
                INSERT INTO forum.board_moderator (board_id, user_id, granted_by)
                SELECT ?, 9_581_000 + g, ?
                  FROM generate_series(1, 2000) AS g
                """, BULK_BOARD_START_ID, GLOBAL_MOD_ID);

        jdbc.execute("VACUUM ANALYZE forum.topic");
        jdbc.execute("VACUUM ANALYZE forum.board");
        jdbc.execute("VACUUM ANALYZE forum.board_moderator");
        jdbc.execute("VACUUM ANALYZE identity.user_account");

        CapturingNamedJdbc capturingJdbc = new CapturingNamedJdbc(dataSource);
        JdbcForumSearchIndexLoader probed = new JdbcForumSearchIndexLoader(capturingJdbc);

        // Use a short 2-char token so trigram GIN indexes cannot mask a missing B-tree/partial index
        boolean matched = probed.hasPrivilegedOrRestrictedBodyMatch(
                "zz", ForumSearchViewer.ofAccount(STANDARD_VIEWER_ID, "USER"));
        assertFalse(matched);
        assertEquals(3, capturingJdbc.queries.size(),
                "Expected 3 split probes (restricted, author, board moderator) when none match");

        String restrictedPlan = capturingJdbc.explain(0);
        assertTrue(restrictedPlan.contains("idx_forum_topic_published_restricted"),
                "Expected restricted-topic probe to use idx_forum_topic_published_restricted:\n" + restrictedPlan);
        assertFalse(restrictedPlan.contains("Seq Scan on topic"),
                "Expected restricted-topic probe to avoid Seq Scan on topic:\n" + restrictedPlan);

        String authorPlan = capturingJdbc.explain(1);
        assertTrue(authorPlan.contains("idx_forum_topic_author"),
                "Expected author-topic probe to use idx_forum_topic_author*:\n" + authorPlan);
        assertFalse(authorPlan.contains("Seq Scan on topic"),
                "Expected author-topic probe to avoid Seq Scan on topic:\n" + authorPlan);

        String boardModPlan = capturingJdbc.explain(2);
        assertTrue(boardModPlan.contains("idx_board_moderator_user"),
                "Expected board-moderator probe to use idx_board_moderator_user:\n" + boardModPlan);
        assertFalse(boardModPlan.contains("Seq Scan on topic"),
                "Expected board-moderator probe to avoid Seq Scan on topic:\n" + boardModPlan);
    }

    private void seedUser(long id, String username, String role) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', ?, 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, username, role);
    }

    private long seedTopic(long boardId, long authorId, String title, String searchText, String viewAccess) {
        return jdbc.queryForObject("""
                INSERT INTO forum.topic (
                    board_id, author_id, type, title, content_html, search_text,
                    status, view_access, published_at, last_reply_at, created_at, updated_at
                ) VALUES (?, ?, 'DISCUSSION', ?, '<p>' || ? || '</p>', ?,
                          'PUBLISHED', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                RETURNING id
                """, Long.class, boardId, authorId, title, searchText, searchText, viewAccess);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM forum.reply WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id BETWEEN ? AND ?)",
                PUBLIC_BOARD_ID, BULK_BOARD_END_ID);
        jdbc.update("DELETE FROM forum.board_moderator WHERE board_id BETWEEN ? AND ?",
                PUBLIC_BOARD_ID, BULK_BOARD_END_ID);
        jdbc.update("DELETE FROM forum.topic WHERE board_id BETWEEN ? AND ?",
                PUBLIC_BOARD_ID, BULK_BOARD_END_ID);
        jdbc.update("DELETE FROM forum.board WHERE id BETWEEN ? AND ?",
                PUBLIC_BOARD_ID, BULK_BOARD_END_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id BETWEEN ? AND ?", 9_581_001L, 9_583_000L);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?, ?, ?, ?)",
                AUTHOR_ID, STANDARD_VIEWER_ID, VIP_VIEWER_ID, BOARD_MOD_ID, GLOBAL_MOD_ID, BULK_AUTHOR_ID);
    }

    private record CapturedQuery(String sql, SqlParameterSource params) {
    }

    private static final class CapturingNamedJdbc extends NamedParameterJdbcTemplate {
        private final List<CapturedQuery> queries = new ArrayList<>();

        private CapturingNamedJdbc(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public <T> T queryForObject(String sql, SqlParameterSource paramSource, Class<T> requiredType) {
            queries.add(new CapturedQuery(sql, paramSource));
            return super.queryForObject(sql, paramSource, requiredType);
        }

        @Override
        public <T> List<T> queryForList(String sql, SqlParameterSource paramSource, Class<T> elementType) {
            if (!sql.startsWith("EXPLAIN ")) {
                queries.add(new CapturedQuery(sql, paramSource));
            }
            return super.queryForList(sql, paramSource, elementType);
        }

        private String explain(int index) {
            CapturedQuery captured = queries.get(index);
            List<String> lines = super.queryForList(
                    "EXPLAIN (ANALYZE, BUFFERS) " + captured.sql(), captured.params(), String.class);
            return String.join("\n", lines);
        }
    }
}
