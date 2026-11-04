package com.eypasoft.euframe.interaction.adapter.out.persistence;

import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.CoEngagement;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.Engagement;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.EngagementKind;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 推荐消费的互动统计，在真 PostgreSQL 上验证：互动的口径、查看者本人与系统占位账号被排除、共现计数与截断。 */
class JdbcEngagementSignalAdapterIntegrationTest {
    private static final long VIEWER = 9_410_101L;
    private static final long ALICE = 9_410_102L;
    private static final long BOB = 9_410_103L;
    private static final long CAROL = 9_410_104L;
    private static final List<Long> USERS = List.of(VIEWER, ALICE, BOB, CAROL);
    /** 系统占位账号（AccountStatus.SYSTEM），像老站迁移的「历史访客」 */
    private static final long GUEST_PLACEHOLDER = 9_410_105L;

    private static final long SEED = 9_410_001L;
    private static final long SIBLING = 9_410_002L;
    private static final long BOB_ONLY = 9_410_003L;
    private static final long CAROL_ONLY = 9_410_004L;
    private static final List<Long> ARTICLES = List.of(SEED, SIBLING, BOB_ONLY, CAROL_ONLY);

    private JdbcTemplate jdbc;
    private JdbcEngagementSignalAdapter signals;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        signals = new JdbcEngagementSignalAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        USERS.forEach(this::user);
        ARTICLES.forEach(this::article);
        // Alice、Bob 都赞了种子和它的「兄弟」；Bob 还评论了另一部；Carol 只评论过种子、赞过另一部
        like(ALICE, SEED, "2026-09-01T00:00:00Z");
        like(ALICE, SIBLING, "2026-09-02T00:00:00Z");
        like(BOB, SEED, "2026-09-01T00:00:00Z");
        like(BOB, SIBLING, "2026-09-02T00:00:00Z");
        comment(BOB, BOB_ONLY, "VISIBLE", "2026-09-03T00:00:00Z");
        comment(BOB, BOB_ONLY, "VISIBLE", "2026-09-04T00:00:00Z");
        comment(CAROL, SEED, "VISIBLE", "2026-09-01T00:00:00Z");
        comment(CAROL, SIBLING, "HIDDEN", "2026-09-02T00:00:00Z");
        like(CAROL, CAROL_ONLY, "2026-09-02T00:00:00Z");
        // 查看者自己也赞过这两部：不能算进任何人数里
        like(VIEWER, SEED, "2026-09-05T00:00:00Z");
        like(VIEWER, SIBLING, "2026-09-05T00:00:00Z");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void coEngagementCountsSharedEngagersWithoutTheViewerOrHiddenComments() {
        assertThat(signals.findCoEngagements(List.of(SEED), VIEWER, 10)).containsExactly(
                // Alice、Bob 共同互动；种子有 Alice、Bob、Carol 三人；兄弟只有 Alice、Bob（Carol 的评论已隐藏）。
                // 查看者自己两部都赞过——算进去就会变成 3 / 4 / 3
                new CoEngagement(SEED, SIBLING, 2, 3, 2),
                // 各有一人，按作品 id 倒序
                new CoEngagement(SEED, CAROL_ONLY, 1, 3, 1),
                new CoEngagement(SEED, BOB_ONLY, 1, 3, 1));
    }

    @Test
    void theSystemPlaceholderAccountIsNotCountedAsAPerson() {
        placeholder(GUEST_PLACEHOLDER);
        comment(GUEST_PLACEHOLDER, SEED, "VISIBLE", "2026-09-01T00:00:00Z");
        comment(GUEST_PLACEHOLDER, BOB_ONLY, "VISIBLE", "2026-09-01T00:00:00Z");

        // 当成一个人的话：种子变成 4 位互动者，「只有 Bob」那部与种子共享 2 人
        assertThat(signals.findCoEngagements(List.of(SEED), VIEWER, 10)).containsExactly(
                new CoEngagement(SEED, SIBLING, 2, 3, 2),
                new CoEngagement(SEED, CAROL_ONLY, 1, 3, 1),
                new CoEngagement(SEED, BOB_ONLY, 1, 3, 1));
    }

    @Test
    void coEngagementKeepsTheMostSharedArticlesPerSeed() {
        assertThat(signals.findCoEngagements(List.of(SEED), VIEWER, 1))
                .containsExactly(new CoEngagement(SEED, SIBLING, 2, 3, 2));
    }

    @Test
    void recentEngagementsMergeLikesAndTheLatestCommentPerArticle() {
        assertThat(signals.findRecentEngagements(BOB, 10)).containsExactly(
                new Engagement(BOB_ONLY, EngagementKind.COMMENT, Instant.parse("2026-09-04T00:00:00Z")),
                new Engagement(SIBLING, EngagementKind.LIKE, Instant.parse("2026-09-02T00:00:00Z")),
                new Engagement(SEED, EngagementKind.LIKE, Instant.parse("2026-09-01T00:00:00Z")));
        assertThat(signals.findRecentEngagements(BOB, 2)).extracting(Engagement::articleId)
                .containsExactly(BOB_ONLY, SIBLING);
        // 被隐藏的评论不是互动
        assertThat(signals.findRecentEngagements(CAROL, 10)).extracting(Engagement::articleId)
                .containsExactly(CAROL_ONLY, SEED);
    }

    private void user(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "engagement-user-" + id);
    }

    private void placeholder(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 2, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "engagement-placeholder-" + id);
    }

    private void article(long id) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Engagement integration', '', CURRENT_TIMESTAMP)
                """, id, VIEWER);
    }

    private void like(long userId, long articleId, String at) {
        jdbc.update("""
                INSERT INTO interaction.article_reaction (article_id, user_id, reaction_type, created_at)
                VALUES (?, ?, 'LIKE', ?)
                """, articleId, userId, Timestamp.from(Instant.parse(at)));
    }

    private void comment(long userId, long articleId, String status, String at) {
        jdbc.update("""
                INSERT INTO interaction.comment (article_id, user_id, content_text, status, created_at, updated_at)
                VALUES (?, ?, 'engagement', ?, ?, ?)
                """, articleId, userId, status, Timestamp.from(Instant.parse(at)), Timestamp.from(Instant.parse(at)));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", VIEWER);
        for (long user : USERS) jdbc.update("DELETE FROM identity.user_account WHERE id = ?", user);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", GUEST_PLACEHOLDER);
    }
}
