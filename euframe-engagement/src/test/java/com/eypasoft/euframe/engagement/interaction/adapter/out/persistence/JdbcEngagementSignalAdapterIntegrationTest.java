package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.CoEngagement;
import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.Engagement;
import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.EngagementKind;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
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
    private static final long BANNED_USER = 9_410_106L;
    private static final long NOISE_USER_START = 9_415_000L;
    private static final long NOISE_USER_END = 9_415_999L;

    private static final long SEED = 9_410_001L;
    private static final long SIBLING = 9_410_002L;
    private static final long BOB_ONLY = 9_410_003L;
    private static final long CAROL_ONLY = 9_410_004L;
    private static final long ISOLATED_SEED = 9_410_005L;
    private static final List<Long> ARTICLES = List.of(SEED, SIBLING, BOB_ONLY, CAROL_ONLY);

    private JdbcTemplate jdbc;
    private NamedParameterJdbcTemplate namedJdbc;
    private JdbcEngagementSignalAdapter signals;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        signals = new JdbcEngagementSignalAdapter(namedJdbc);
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

    @Test
    void userWhoBothLikesAndCommentsCountsOnceInSharedAndPopularity() {
        // Alice 同时赞并评论了种子与兄弟；Carol 也给种子补了赞——均只应按人去重计 1 次
        comment(ALICE, SEED, "VISIBLE", "2026-09-02T12:00:00Z");
        comment(ALICE, SIBLING, "VISIBLE", "2026-09-02T12:00:00Z");
        like(CAROL, SEED, "2026-09-02T12:00:00Z");

        assertThat(signals.findCoEngagements(List.of(SEED), VIEWER, 10)).containsExactly(
                new CoEngagement(SEED, SIBLING, 2, 3, 2),
                new CoEngagement(SEED, CAROL_ONLY, 1, 3, 1),
                new CoEngagement(SEED, BOB_ONLY, 1, 3, 1));
    }

    @Test
    void emptySeedsOrSeedsWithoutCoEngagementsReturnEmpty() {
        assertThat(signals.findCoEngagements(List.of(), VIEWER, 10)).isEmpty();
        assertThat(signals.findCoEngagements(List.of(SEED), VIEWER, 0)).isEmpty();

        article(ISOLATED_SEED);
        // 只有查看者自己互动过，没有任何其他真人的共现
        like(VIEWER, ISOLATED_SEED, "2026-09-05T00:00:00Z");
        assertThat(signals.findCoEngagements(List.of(ISOLATED_SEED), VIEWER, 10)).isEmpty();
    }

    @Test
    void multiSeedOrderingAndAccountStandingMatchIsPersonSemantics() {
        placeholder(GUEST_PLACEHOLDER);
        comment(GUEST_PLACEHOLDER, SEED, "VISIBLE", "2026-09-01T00:00:00Z");
        comment(GUEST_PLACEHOLDER, SIBLING, "VISIBLE", "2026-09-01T00:00:00Z");
        userWithStatus(BANNED_USER, 0);
        like(BANNED_USER, SEED, "2026-09-01T00:00:00Z");
        like(BANNED_USER, SIBLING, "2026-09-02T00:00:00Z");

        // BANNED 账号在 AccountStandingSql.isPerson 中仍计为真人（非 SYSTEM 占位账号），
        // SYSTEM 占位账号与 VIEWER 均被排除；结果按 seed_id 升序、shared 降序、article_id 降序。
        assertThat(signals.findCoEngagements(List.of(SIBLING, SEED), VIEWER, 10)).containsExactly(
                new CoEngagement(SEED, SIBLING, 3, 4, 3),
                new CoEngagement(SEED, CAROL_ONLY, 1, 4, 1),
                new CoEngagement(SEED, BOB_ONLY, 1, 4, 1),
                new CoEngagement(SIBLING, SEED, 3, 3, 4),
                new CoEngagement(SIBLING, BOB_ONLY, 1, 3, 1));
    }

    @Test
    void coEngagementQueryPlanUsesIndexesOnReactionAndCommentTables() {
        // 填充足够多的无关历史互动并 ANALYZE，使 PostgreSQL 成本优化器按真实统计选择索引扫描而非全表扫描
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                SELECT g, 'engagement-noise-user-' || g, 'integration-test', 'USER', 1,
                       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0
                FROM generate_series(?, ?) AS g
                """, NOISE_USER_START, NOISE_USER_END);
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                SELECT 9415000 + g, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Noise ' || g, '', CURRENT_TIMESTAMP
                FROM generate_series(1, 2000) AS g
                """, VIEWER);
        jdbc.update("""
                INSERT INTO interaction.article_reaction (article_id, user_id, reaction_type, created_at)
                SELECT 9415000 + ((g - 1) % 2000) + 1,
                       ? + (((g - 1) % 1000 + (g - 1) / 2000) % 1000),
                       'LIKE',
                       TIMESTAMPTZ '2026-08-01T00:00:00Z' + (g || ' seconds')::interval
                FROM generate_series(1, 4000) AS g
                """, NOISE_USER_START);
        jdbc.update("""
                INSERT INTO interaction.comment (article_id, user_id, content_text, status, created_at, updated_at)
                SELECT 9415000 + ((g - 1) % 2000) + 1,
                       ? + ((g - 1) % 1000),
                       'noise',
                       'VISIBLE',
                       TIMESTAMPTZ '2026-08-01T00:00:00Z' + (g || ' seconds')::interval,
                       TIMESTAMPTZ '2026-08-01T00:00:00Z' + (g || ' seconds')::interval
                FROM generate_series(1, 4000) AS g
                """, NOISE_USER_START);
        jdbc.execute("ANALYZE interaction.article_reaction");
        jdbc.execute("ANALYZE interaction.comment");

        String plan = String.join("\n", namedJdbc.queryForList(
                "EXPLAIN (FORMAT TEXT) " + JdbcEngagementSignalAdapter.CO_ENGAGEMENTS_SQL,
                new MapSqlParameterSource("seedIds", List.of(SEED))
                        .addValue("viewerId", VIEWER)
                        .addValue("perSeedLimit", 10)
                        .addValue("maxSeedEngagers", JdbcEngagementSignalAdapter.MAX_SEED_ENGAGERS),
                String.class));

        assertThat(plan)
                .as("Query plan should use indexes and avoid sequential scans on engagement tables:\n%s", plan)
                .contains("idx_article_reaction_article_like_recent")
                .contains("idx_article_reaction_user_created")
                .contains("idx_comment_user_latest")
                .contains("Limit")
                .doesNotContain("Seq Scan on article_reaction")
                .doesNotContain("Seq Scan on comment");
        assertThat(plan)
                .as("Comment article lookup should use an article-keyed index:\n%s", plan)
                .containsAnyOf("idx_comment_article_latest", "idx_comment_article_user_visible");

        assertThat(signals.findCoEngagements(List.of(SEED), VIEWER, 10)).containsExactly(
                new CoEngagement(SEED, SIBLING, 2, 3, 2),
                new CoEngagement(SEED, CAROL_ONLY, 1, 3, 1),
                new CoEngagement(SEED, BOB_ONLY, 1, 3, 1));
    }

    @Test
    void viralSeedUsesOrderedIndexScanWithLimitAndSamplesMostRecentEngagers() {
        long recentOnly = 9_410_006L;
        long oldestOnly = 9_410_007L;
        article(recentOnly);
        article(oldestOnly);

        // 为爆款种子灌入 1000 位互动者的点赞和评论（超过 MAX_SEED_ENGAGERS = 500 上限）
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                SELECT g, 'engagement-noise-user-' || g, 'integration-test', 'USER', 1,
                       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0
                FROM generate_series(?, ?) AS g
                """, NOISE_USER_START, NOISE_USER_END);
        jdbc.update("""
                INSERT INTO interaction.article_reaction (article_id, user_id, reaction_type, created_at)
                SELECT ?, g, 'LIKE',
                       TIMESTAMPTZ '2026-09-10T00:00:00Z' + ((g - ?) || ' seconds')::interval
                FROM generate_series(?, ?) AS g
                """, SEED, NOISE_USER_START, NOISE_USER_START, NOISE_USER_END);
        jdbc.update("""
                INSERT INTO interaction.comment (article_id, user_id, content_text, status, created_at, updated_at)
                SELECT ?, g, 'viral-comment', 'VISIBLE',
                       TIMESTAMPTZ '2026-09-10T00:00:00Z' + ((g - ?) || ' seconds')::interval,
                       TIMESTAMPTZ '2026-09-10T00:00:00Z' + ((g - ?) || ' seconds')::interval
                FROM generate_series(?, ?) AS g
                """, SEED, NOISE_USER_START, NOISE_USER_START, NOISE_USER_START, NOISE_USER_END);

        // 最早的互动者（被 500 上限截断掉）喜欢了 oldestOnly；最新的互动者（在 500 窗口内）喜欢了 recentOnly
        like(NOISE_USER_START, oldestOnly, "2026-09-11T00:00:00Z");
        like(NOISE_USER_END, recentOnly, "2026-09-11T00:00:00Z");
        jdbc.execute("ANALYZE interaction.article_reaction");
        jdbc.execute("ANALYZE interaction.comment");

        // 当单种子估算行数大于 :maxSeedEngagers 时，PostgreSQL 对点赞与评论分支均选择按索引顺序扫描并在 LIMIT 处早停
        String plan = String.join("\n", namedJdbc.queryForList(
                "EXPLAIN (FORMAT TEXT) " + JdbcEngagementSignalAdapter.CO_ENGAGEMENTS_SQL,
                new MapSqlParameterSource("seedIds", List.of(SEED))
                        .addValue("viewerId", VIEWER)
                        .addValue("perSeedLimit", 10)
                        .addValue("maxSeedEngagers", 50),
                String.class));

        assertThat(plan)
                .as("Viral seed plan should use ordered index scans with LIMIT on both reaction and comment branches:\n%s",
                        plan)
                .containsAnyOf(
                        "Index Only Scan using idx_article_reaction_article_like_recent",
                        "Index Scan using idx_article_reaction_article_like_recent")
                .containsAnyOf(
                        "Index Only Scan using idx_comment_article_latest",
                        "Index Scan using idx_comment_article_latest")
                .contains("Limit");

        List<CoEngagement> result = signals.findCoEngagements(List.of(SEED), VIEWER, 10);
        assertThat(result)
                .extracting(CoEngagement::articleId)
                .contains(recentOnly)
                .doesNotContain(oldestOnly);
        assertThat(result)
                .filteredOn(e -> e.articleId() == recentOnly)
                .containsExactly(new CoEngagement(SEED, recentOnly, 1, 1003, 1));
    }

    @Test
    void boundedSamplingPreservesDeduplicationAndTieBreakOrderingParity() {
        // 使用独立用户与作品验证：同一时刻三个用户同时互动（其中 userA 与 userB 同秒点赞，userC 同秒评论），
        // maxSeedEngagers = 2 时按 created_at DESC, user_id DESC 确定性保留 userC 与 userB，
        // 排除 user_id 较小的 userA；并且重复的 seedIds 与重复评论不会造成重复计数。
        long userA = NOISE_USER_START;
        long userB = NOISE_USER_START + 1;
        long userC = NOISE_USER_START + 2;
        user(userA);
        user(userB);
        user(userC);

        long tieSeed = 9_410_008L;
        long aTarget = 9_410_009L;
        long bTarget = 9_410_010L;
        long cTarget = 9_410_011L;
        article(tieSeed);
        article(aTarget);
        article(bTarget);
        article(cTarget);

        String sameInstant = "2026-09-20T00:00:00Z";
        like(userA, tieSeed, sameInstant);
        like(userB, tieSeed, sameInstant);
        comment(userB, tieSeed, "VISIBLE", "2026-09-19T00:00:00Z");
        comment(userC, tieSeed, "VISIBLE", sameInstant);
        comment(userC, tieSeed, "VISIBLE", "2026-09-19T00:00:00Z");

        like(userA, aTarget, "2026-09-21T00:00:00Z");
        like(userB, bTarget, "2026-09-21T00:00:00Z");
        like(userC, cTarget, "2026-09-21T00:00:00Z");

        List<CoEngagement> bounded = namedJdbc.query(
                JdbcEngagementSignalAdapter.CO_ENGAGEMENTS_SQL,
                new MapSqlParameterSource("seedIds", List.of(tieSeed, tieSeed))
                        .addValue("viewerId", VIEWER)
                        .addValue("perSeedLimit", 10)
                        .addValue("maxSeedEngagers", 2),
                (rs, rowNumber) -> new CoEngagement(
                        rs.getLong("seed_id"), rs.getLong("article_id"), rs.getInt("shared"),
                        rs.getInt("seed_engagers"), rs.getInt("article_engagers")));

        assertThat(bounded).containsExactly(
                new CoEngagement(tieSeed, cTarget, 1, 3, 1),
                new CoEngagement(tieSeed, bTarget, 1, 3, 1));
    }

    private void user(long id) {
        userWithStatus(id, 1);
    }

    private void placeholder(long id) {
        userWithStatus(id, 2);
    }

    private void userWithStatus(long id, int status) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "engagement-user-" + id, status);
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
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", GUEST_PLACEHOLDER, BANNED_USER);
        jdbc.update("DELETE FROM identity.user_account WHERE id BETWEEN ? AND ?", NOISE_USER_START, NOISE_USER_END);
    }
}
