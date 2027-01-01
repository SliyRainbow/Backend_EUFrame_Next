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
    void viralSeedUsesOrderedIndexScansWithLimitAndBoundsSampleToMostRecentEngagers() {
        long viralSeed = 9_410_010L;
        long oldTarget = 9_410_011L;
        long recentTarget = 9_410_012L;
        article(viralSeed);
        article(oldTarget);
        article(recentTarget);

        // 构造 600 位真人用户对同一爆款种子点赞与评论，超过 MAX_SEED_ENGAGERS (500) 上限
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                SELECT g, 'engagement-noise-user-' || g, 'integration-test', 'USER', 1,
                       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0
                FROM generate_series(?, ?) AS g
                """, NOISE_USER_START, NOISE_USER_START + 599);
        jdbc.update("""
                INSERT INTO interaction.article_reaction (article_id, user_id, reaction_type, created_at)
                SELECT ?, ? + (g - 1), 'LIKE',
                       TIMESTAMPTZ '2026-08-01T00:00:00Z' + (g || ' seconds')::interval
                FROM generate_series(1, 600) AS g
                """, viralSeed, NOISE_USER_START);
        jdbc.update("""
                INSERT INTO interaction.comment (article_id, user_id, content_text, status, created_at, updated_at)
                SELECT ?, ? + (g - 1), 'viral-comment-' || g, 'VISIBLE',
                       TIMESTAMPTZ '2026-08-01T00:00:00Z' + (g || ' seconds')::interval,
                       TIMESTAMPTZ '2026-08-01T00:00:00Z' + (g || ' seconds')::interval
                FROM generate_series(1, 600) AS g
                """, viralSeed, NOISE_USER_START);
        // 最早的 5 位用户（排名 596..600，在 500 采样窗口之外）赞了 oldTarget；
        // 最新的 2 位用户（排名 1..2，在 500 采样窗口内）赞了 recentTarget。
        for (int i = 0; i < 5; i++) {
            like(NOISE_USER_START + i, oldTarget, "2026-09-01T00:00:00Z");
        }
        like(NOISE_USER_START + 598, recentTarget, "2026-09-01T00:00:00Z");
        like(NOISE_USER_START + 599, recentTarget, "2026-09-01T00:00:00Z");

        jdbc.execute("ANALYZE interaction.article_reaction");
        jdbc.execute("ANALYZE interaction.comment");

        String plan = String.join("\n", namedJdbc.queryForList(
                "EXPLAIN (FORMAT TEXT) " + JdbcEngagementSignalAdapter.CO_ENGAGEMENTS_SQL,
                new MapSqlParameterSource("seedIds", List.of(viralSeed))
                        .addValue("viewerId", VIEWER)
                        .addValue("perSeedLimit", 10)
                        .addValue("maxSeedEngagers", 50),
                String.class));

        String seedEngagersPlan = plan.substring(
                plan.indexOf("CTE seed_engagers"),
                plan.indexOf("CTE distinct_seed_users"));
        assertThat(seedEngagersPlan)
                .as("Viral seed raw_seed_engagers plan should use ordered index scans under Limit for both reactions and comments:\n%s",
                        seedEngagersPlan)
                .contains("Limit")
                .containsAnyOf(
                        "Index Scan using idx_article_reaction_article_like_recent",
                        "Index Only Scan using idx_article_reaction_article_like_recent")
                .contains("Index Scan using idx_comment_article_latest")
                .doesNotContain("Seq Scan");

        // 仅采样最近 500 位互动者：oldTarget 不应出现在共现结果中，recentTarget 应命中且 seedEngagers 保留全量 600
        assertThat(signals.findCoEngagements(List.of(viralSeed), VIEWER, 10)).containsExactly(
                new CoEngagement(viralSeed, recentTarget, 2, 600, 2));
    }

    @Test
    void boundedSamplingDeduplicatesAndBreaksTimestampTiesByUserIdDesc() {
        long tieSeed = 9_410_020L;
        long lowTarget = 9_410_021L;
        long midTarget = 9_410_022L;
        long highTarget = 9_410_023L;
        long lowUser = NOISE_USER_START;
        long midUser = NOISE_USER_START + 1;
        long highUser = NOISE_USER_START + 2;
        user(lowUser);
        user(midUser);
        user(highUser);
        article(tieSeed);
        article(lowTarget);
        article(midTarget);
        article(highTarget);

        // lowUser < midUser < highUser，三人在同一时刻与 tieSeed 互动；highUser 同时点赞并多次评论，只应占 1 个采样名额
        String sameTime = "2026-09-10T00:00:00Z";
        like(lowUser, tieSeed, sameTime);
        like(midUser, tieSeed, sameTime);
        like(highUser, tieSeed, sameTime);
        comment(highUser, tieSeed, "VISIBLE", sameTime);
        comment(highUser, tieSeed, "VISIBLE", "2026-09-09T00:00:00Z");

        like(lowUser, lowTarget, "2026-09-11T00:00:00Z");
        like(midUser, midTarget, "2026-09-11T00:00:00Z");
        like(highUser, highTarget, "2026-09-11T00:00:00Z");

        // maxSeedEngagers = 2 时，按 (created_at DESC, user_id DESC) 保留 highUser 和 midUser，排除 lowUser；
        // 同时传入重复的 seedIds，验证去重后结果完全一致。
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
                new CoEngagement(tieSeed, highTarget, 1, 3, 1),
                new CoEngagement(tieSeed, midTarget, 1, 3, 1));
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
