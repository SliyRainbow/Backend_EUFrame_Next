package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamCursor;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamFilter;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamSort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 列表栏目筛选的 SQL 谓词。
 *
 * 这一层只能用真库测：谓词全在拼出来的 SQL 里（featured 列、type、accepted_reply_id、
 * poll 的 EXISTS、board_follow 的 EXISTS），mock 掉 JdbcTemplate 就什么都没验到。
 */
class JdbcForumTopicFilterIntegrationTest {

    @Test
    void searchCannotRevealRestrictedBoardsOrMatchHiddenBodyText() {
        var anonymous = com.eypasoft.euframe.forum.application.query.ForumSearchViewer.anonymous();
        var member = new com.eypasoft.euframe.forum.application.query.ForumSearchViewer(FOLLOWER_ID, false, false);
        adapter.updateContent(plain, new com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicContentPatch(
                null, null, "public-search-title",
                "<p>searchablepublic</p><div data-hide=\"signin\">secretneedle<div>nestedsecret</div></div>", null, "PUBLIC"));
        assertEquals(1, adapter.countPublishedByKeyword("searchablepublic", anonymous));
        assertEquals(0, adapter.countPublishedByKeyword("secretneedle", member));
        assertEquals(0, adapter.countPublishedByKeyword("nestedsecret", member));
        assertEquals(0, adapter.countPublishedByKeyword("data-hide", anonymous));

        jdbc.update("UPDATE forum.board SET view_access = 'SIGNIN' WHERE id = ?", BOARD_ID);
        assertEquals(0, adapter.countPublishedByKeyword("public-search-title", anonymous));
        assertTrue(adapter.searchPublished("public-search-title", 0, 20, anonymous).isEmpty());
        assertEquals(1, adapter.countPublishedByKeyword("public-search-title", member));

        jdbc.update("UPDATE forum.board SET view_access = 'PUBLIC' WHERE id = ?", BOARD_ID);
        jdbc.update("UPDATE forum.topic SET view_access = 'REPLY' WHERE id = ?", plain);
        assertEquals(0, adapter.countPublishedByKeyword("searchablepublic", member));
        var rows = adapter.searchPublished("public-search-title", 0, 20, member);
        assertEquals(1, rows.size());
        assertEquals("", rows.getFirst().contentHtml());
    }
    private static final long BOARD_ID = 9_500_001L;
    private static final long SECOND_BOARD_ID = 9_500_002L;
    private static final long MAX_SEEDED_BOARD_ID = 9_500_011L;
    private static final long AUTHOR_ID = 9_500_101L;
    private static final long FOLLOWER_ID = 9_500_102L;
    private static final long BANNED_AUTHOR_ID = 9_500_103L;
    private static final long TAG_ID = 9_500_201L;

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcForumTopicAdapter adapter;
    private long plain;
    private long featured;
    private long question;
    private long solved;
    private long poll;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcForumTopicAdapter(new NamedParameterJdbcTemplate(dataSource),
                new com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer());
        cleanup();

        seedUser(AUTHOR_ID, "forum-filter-author-");
        seedUser(FOLLOWER_ID, "forum-filter-follower-");
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status)
                VALUES (?, 'filter-probe', '筛选测试版块', 0, 'ACTIVE')
                """, BOARD_ID);

        plain = seedTopic("普通讨论帖", "DISCUSSION", false, null);
        featured = seedTopic("精华帖", "DISCUSSION", true, null);
        question = seedTopic("未解决的提问", "QUESTION", false, null);
        solved = seedTopic("已解决的提问", "QUESTION", false, null);
        poll = seedTopic("投票帖", "DISCUSSION", false, null);

        // 已解决 = 有采纳回复
        long acceptedReply = jdbc.queryForObject("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, content_html)
                VALUES (?, ?, 1, '<p>答案</p>') RETURNING id
                """, Long.class, solved, AUTHOR_ID);
        jdbc.update("UPDATE forum.topic SET accepted_reply_id = ? WHERE id = ?", acceptedReply, solved);

        jdbc.update("INSERT INTO forum.poll (topic_id, kind) VALUES (?, 'SINGLE')", poll);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    private void seedUser(long id, String prefix) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, prefix + id);
    }

    private long seedTopic(String title, String type, boolean isFeatured, String pinnedScope) {
        return jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, status, published_at,
                                         featured, pinned_scope)
                VALUES (?, ?, ?, ?, '<p>正文</p>', 'PUBLISHED', CURRENT_TIMESTAMP, ?, COALESCE(?, 'NONE')) RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID, type, title, isFeatured, pinnedScope);
    }

    private List<Long> streamIds(StreamFilter filter, Long viewerId) {
        return adapter.listStream(BOARD_ID, StreamSort.NEWEST, filter, viewerId, false, null, 50)
                .stream().map(TopicRecord::id).toList();
    }

    @Test
    void postingWindowAcceptsFullWidthAccountIds() {
        adapter.lockAuthorPostingWindow(4_000_000_001L);
    }

    @Test
    void allReturnsEveryPublishedTopicOfTheBoard() {
        assertEquals(5, streamIds(StreamFilter.ALL, null).size());
    }

    @Test
    void featuredQuestionSolvedAndPollNarrowToTheirOwnTopics() {
        assertEquals(List.of(featured), streamIds(StreamFilter.FEATURED, null));
        // 问答栏目含未解决与已解决；已解决栏目只含被采纳过的
        assertEquals(List.of(solved, question), streamIds(StreamFilter.QUESTION, null));
        assertEquals(List.of(solved), streamIds(StreamFilter.SOLVED, null));
        assertEquals(List.of(poll), streamIds(StreamFilter.POLL, null));
        assertTrue(streamIds(StreamFilter.ALL, null).contains(plain));
    }

    @Test
    void followingIsEmptyForGuestsAndForUsersWhoFollowNothing() {
        // 游客：不能退化成全站流，否则"我关注的"栏目会变成"全部"
        assertEquals(List.of(), streamIds(StreamFilter.FOLLOWING, null));
        assertEquals(List.of(), streamIds(StreamFilter.FOLLOWING, FOLLOWER_ID));
    }

    @Test
    void followingReturnsTopicsOfFollowedBoardsOnly() {
        jdbc.update("INSERT INTO forum.board_follow (board_id, user_id) VALUES (?, ?)", BOARD_ID, FOLLOWER_ID);
        assertEquals(5, streamIds(StreamFilter.FOLLOWING, FOLLOWER_ID).size());
        // 别人没关注就还是看不到
        assertEquals(List.of(), streamIds(StreamFilter.FOLLOWING, AUTHOR_ID));
    }

    /**
     * 版块级 allow_view：受限版块的帖子对没资格的人应当整批消失，而不是"列出来再上锁"。
     * 游客那一路还顺带盯住 `:viewerId IS NOT NULL` 的显式类型转换——少了它 PG 会拒绝推断参数类型。
     */
    @Test
    void boardViewAccessHidesTopicsFromViewersWithoutTheRank() {
        jdbc.update("UPDATE forum.board SET view_access = 'SIGNIN' WHERE id = ?", BOARD_ID);
        assertEquals(List.of(), streamIds(StreamFilter.ALL, null));
        assertEquals(5, streamIds(StreamFilter.ALL, FOLLOWER_ID).size());

        jdbc.update("UPDATE forum.board SET view_access = 'VIP' WHERE id = ?", BOARD_ID);
        assertEquals(List.of(), streamIds(StreamFilter.ALL, FOLLOWER_ID));
        assertEquals(5, adapter.listStream(BOARD_ID, StreamSort.NEWEST, StreamFilter.ALL,
                FOLLOWER_ID, true, null, 50).size());
    }

    @Test
    void pinnedSectionObeysTheActiveFilter() {
        jdbc.update("UPDATE forum.topic SET pinned_scope = 'BOARD' WHERE id IN (?, ?)", plain, featured);

        List<Long> allPinned = adapter.listPinned(BOARD_ID, StreamFilter.ALL, null, false)
                .stream().map(TopicRecord::id).toList();
        assertTrue(allPinned.containsAll(List.of(plain, featured)));

        // 精华栏目里不该冒出非精华的置顶帖
        List<Long> featuredPinned = adapter.listPinned(BOARD_ID, StreamFilter.FEATURED, null, false)
                .stream().map(TopicRecord::id).toList();
        assertEquals(List.of(featured), featuredPinned);

        assertEquals(List.of(), adapter.listPinned(BOARD_ID, StreamFilter.FOLLOWING, null, false));
    }

    @Test
    void pageForAdminAndCountForAdminFilterPaginateAndProjectAuthorStanding() {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 0,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, BANNED_AUTHOR_ID, "forum-filter-banned-" + BANNED_AUTHOR_ID);
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status)
                VALUES (?, 'filter-probe-second', '筛选测试二号版块', 1, 'ACTIVE')
                """, SECOND_BOARD_ID);

        long pendingBoard1 = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, status, created_at)
                VALUES (?, ?, 'DISCUSSION', 'admin-kw-alpha-pending', '<p>pending</p>', 'PENDING',
                        TIMESTAMPTZ '2026-02-01 10:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, BANNED_AUTHOR_ID);
        long publishedBoard2 = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, status, published_at, created_at)
                VALUES (?, ?, 'DISCUSSION', 'admin-kw-beta-board2', '<p>board2</p>', 'PUBLISHED',
                        TIMESTAMPTZ '2026-02-01 11:00:00+00', TIMESTAMPTZ '2026-02-01 11:00:00+00') RETURNING id
                """, Long.class, SECOND_BOARD_ID, AUTHOR_ID);
        long publishedBoard1 = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, status, published_at, created_at)
                VALUES (?, ?, 'DISCUSSION', 'admin-kw-gamma-board1', '<p>board1</p>', 'PUBLISHED',
                        TIMESTAMPTZ '2026-02-01 12:00:00+00', TIMESTAMPTZ '2026-02-01 12:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID);
        long deletedBoard1 = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, status, created_at)
                VALUES (?, ?, 'DISCUSSION', 'admin-kw-delta-deleted', '<p>deleted</p>', 'DELETED',
                        TIMESTAMPTZ '2026-02-01 13:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID);
        jdbc.update("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, status, created_at)
                VALUES (?, ?, 'DISCUSSION', 'admin-kw-draft', '<p>draft</p>', 'DRAFT',
                        TIMESTAMPTZ '2026-02-01 14:00:00+00')
                """, BOARD_ID, AUTHOR_ID);

        // Default status excludes DRAFT and DELETED
        assertEquals(3L, adapter.countForAdmin(null, null, "admin-kw-"));
        assertEquals(0L, adapter.countForAdmin("DRAFT", null, "admin-kw-"));
        assertEquals(1L, adapter.countForAdmin("DELETED", null, "admin-kw-"));
        assertEquals(1L, adapter.countForAdmin("PENDING", BOARD_ID, "admin-kw-"));
        assertEquals(1L, adapter.countForAdmin(null, SECOND_BOARD_ID, "admin-kw-"));

        // Offset pagination preserves created_at DESC, id DESC order and projects author_in_good_standing
        List<TopicRecord> page0 = adapter.pageForAdmin(null, null, "admin-kw-", 0, 2);
        assertEquals(List.of(publishedBoard1, publishedBoard2), page0.stream().map(TopicRecord::id).toList());
        assertTrue(page0.getFirst().authorInGoodStanding());
        assertEquals("filter-probe", page0.getFirst().boardSlug());
        assertEquals("filter-probe-second", page0.get(1).boardSlug());

        List<TopicRecord> page1 = adapter.pageForAdmin(null, null, "admin-kw-", 2, 2);
        assertEquals(List.of(pendingBoard1), page1.stream().map(TopicRecord::id).toList());
        assertFalse(page1.getFirst().authorInGoodStanding());

        // Explicit DELETED status filter returns deleted topics
        List<TopicRecord> deletedRows = adapter.pageForAdmin("DELETED", BOARD_ID, "admin-kw-", 0, 10);
        assertEquals(List.of(deletedBoard1), deletedRows.stream().map(TopicRecord::id).toList());

        // Verify countForAdmin does not join forum.board and pageForAdmin materializes selected CTE
        CapturingNamedJdbc capturingJdbc = new CapturingNamedJdbc(dataSource);
        JdbcForumTopicAdapter probed = new JdbcForumTopicAdapter(capturingJdbc,
                new com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer());
        assertEquals(3L, probed.countForAdmin(null, null, "admin-kw-"));
        String countPlan = capturingJdbc.explainLast();
        assertFalse(countPlan.contains("forum.board") || countPlan.contains(" board "),
                "Expected countForAdmin not to join forum.board:\n" + countPlan);

        probed.pageForAdmin(null, null, "admin-kw-", 0, 2);
        String pagePlan = capturingJdbc.explainLast();
        assertTrue(pagePlan.contains("CTE Scan on selected") || pagePlan.contains("selected"),
                "Expected pageForAdmin to materialize selected CTE:\n" + pagePlan);
    }

    @Test
    void searchPublishedOrdersByRelevanceRedactsRestrictedBodiesAndPaginates() {
        var anonymous = ForumSearchViewer.anonymous();
        var member = new ForumSearchViewer(FOLLOWER_ID, false, false);
        var moderator = new ForumSearchViewer(FOLLOWER_ID, false, true);

        long bodyOnly = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text, status,
                                         published_at, last_reply_at)
                VALUES (?, ?, 'DISCUSSION', 'unrelated-body-topic', '<p>relprobe body match</p>', 'relprobe body match',
                        'PUBLISHED', CURRENT_TIMESTAMP, TIMESTAMPTZ '2026-03-01 15:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID);
        long tagOnly = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text, status,
                                         published_at, last_reply_at)
                VALUES (?, ?, 'DISCUSSION', 'unrelated-tag-topic', '<p>plain text</p>', 'plain text',
                        'PUBLISHED', CURRENT_TIMESTAMP, TIMESTAMPTZ '2026-03-01 14:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID);
        jdbc.update("INSERT INTO forum.tag (id, kind, name) VALUES (?, 'TAG', 'relprobe-tag')", TAG_ID);
        jdbc.update("INSERT INTO forum.topic_tag (topic_id, tag_id) VALUES (?, ?)", tagOnly, TAG_ID);

        long phraseTitle = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text, status,
                                         view_access, published_at, last_reply_at)
                VALUES (?, ?, 'DISCUSSION', 'about relprobe guide', '<p>locked body</p>', 'locked body',
                        'PUBLISHED', 'REPLY', CURRENT_TIMESTAMP, TIMESTAMPTZ '2026-03-01 13:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID);
        long prefixTitleOlder = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text, status,
                                         published_at, last_reply_at)
                VALUES (?, ?, 'DISCUSSION', 'relprobe tutorial older', '<p>prefix older</p>', 'prefix older',
                        'PUBLISHED', CURRENT_TIMESTAMP, TIMESTAMPTZ '2026-03-01 11:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID);
        long prefixTitleNewer = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text, status,
                                         published_at, last_reply_at)
                VALUES (?, ?, 'DISCUSSION', 'relprobe tutorial newer', '<p>prefix newer</p>', 'prefix newer',
                        'PUBLISHED', CURRENT_TIMESTAMP, TIMESTAMPTZ '2026-03-01 12:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID);
        long exactTitle = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text, status,
                                         published_at, last_reply_at)
                VALUES (?, ?, 'DISCUSSION', 'RelProbe', '<p>exact match</p>', 'exact match',
                        'PUBLISHED', CURRENT_TIMESTAMP, TIMESTAMPTZ '2026-03-01 10:00:00+00') RETURNING id
                """, Long.class, BOARD_ID, AUTHOR_ID);

        List<Long> expectedOrder = List.of(exactTitle, prefixTitleNewer, prefixTitleOlder, phraseTitle, tagOnly, bodyOnly);
        List<TopicRecord> allRows = adapter.searchPublished("relprobe", 0, 20, member);
        assertEquals(expectedOrder, allRows.stream().map(TopicRecord::id).toList());

        // Restricted topic body is redacted for unauthorized member, visible to moderator
        TopicRecord redactedRow = allRows.get(3);
        assertEquals(phraseTitle, redactedRow.id());
        assertEquals("", redactedRow.contentHtml());
        List<TopicRecord> moderatorRows = adapter.searchPublished("relprobe", 3, 1, moderator);
        assertEquals(List.of(phraseTitle), moderatorRows.stream().map(TopicRecord::id).toList());
        assertEquals("locked body", moderatorRows.getFirst().contentHtml());

        // Pagination slices preserve exact relevance order
        List<TopicRecord> searchPage0 = adapter.searchPublished("relprobe", 0, 2, anonymous);
        List<TopicRecord> searchPage1 = adapter.searchPublished("relprobe", 2, 2, anonymous);
        List<TopicRecord> searchPage2 = adapter.searchPublished("relprobe", 4, 2, anonymous);
        assertEquals(List.of(exactTitle, prefixTitleNewer), searchPage0.stream().map(TopicRecord::id).toList());
        assertEquals(List.of(prefixTitleOlder, phraseTitle), searchPage1.stream().map(TopicRecord::id).toList());
        assertEquals("", searchPage1.get(1).contentHtml());
        assertEquals(List.of(tagOnly, bodyOnly), searchPage2.stream().map(TopicRecord::id).toList());
        assertEquals("relprobe body match", searchPage2.get(1).contentHtml());
    }

    @Test
    void boardScopedHotScoreAndNewestStreamsUseCompositeIndexes() {
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status)
                SELECT b, 'filter-probe-' || b, '筛选测试版块-' || b, (b - ?)::integer, 'ACTIVE'
                  FROM generate_series(?, ?) AS b
                """, BOARD_ID, BOARD_ID + 1, MAX_SEEDED_BOARD_ID);

        // Seed 2000 published topics on the target board with varied hot_score, score_total, and created_at
        jdbc.update("""
                INSERT INTO forum.topic (
                    board_id, author_id, type, title, content_html, status,
                    published_at, created_at, hot_score, score_total, pinned_scope
                )
                SELECT ?, ?, 'DISCUSSION', '目标版块帖-' || g, '<p>正文</p>', 'PUBLISHED',
                       TIMESTAMPTZ '2026-01-01 00:00:00+00' + (g * INTERVAL '1 minute'),
                       TIMESTAMPTZ '2026-01-01 00:00:00+00' + (g * INTERVAL '1 minute'),
                       (g * 7) % 1000,
                       (g * 13) % 500,
                       'NONE'
                  FROM generate_series(1, 2000) AS g
                """, BOARD_ID, AUTHOR_ID);

        // Seed 2000 published topics across 10 other boards so board-scoped partial indexes beat global/seq scans
        jdbc.update("""
                INSERT INTO forum.topic (
                    board_id, author_id, type, title, content_html, status,
                    published_at, created_at, hot_score, score_total, pinned_scope
                )
                SELECT b, ?, 'DISCUSSION', '其他版块帖-' || b || '-' || g, '<p>正文</p>', 'PUBLISHED',
                       TIMESTAMPTZ '2026-01-01 00:00:00+00' + (g * INTERVAL '1 minute'),
                       TIMESTAMPTZ '2026-01-01 00:00:00+00' + (g * INTERVAL '1 minute'),
                       (g * 11) % 2000,
                       (g * 17) % 1000,
                       'NONE'
                  FROM generate_series(?, ?) AS b
                  CROSS JOIN generate_series(1, 200) AS g
                """, AUTHOR_ID, BOARD_ID + 1, MAX_SEEDED_BOARD_ID);

        jdbc.execute("VACUUM ANALYZE forum.topic");
        jdbc.execute("VACUUM ANALYZE forum.board");
        jdbc.execute("VACUUM ANALYZE identity.user_account");

        CapturingNamedJdbc capturingJdbc = new CapturingNamedJdbc(dataSource);
        JdbcForumTopicAdapter probed = new JdbcForumTopicAdapter(capturingJdbc,
                new com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer());

        // 1. HOT: first page + keyset cursor page
        List<TopicRecord> hotPage1 = probed.listStream(BOARD_ID, StreamSort.HOT, StreamFilter.ALL, null, false, null, 20);
        assertEquals(20, hotPage1.size());
        assertHotOrdered(hotPage1);
        assertUsesCompositeIndexWithoutSort(capturingJdbc.explainLast(), "idx_forum_topic_board_hot", "HOT first page");

        TopicRecord hotLast = hotPage1.getLast();
        List<TopicRecord> hotPage2 = probed.listStream(BOARD_ID, StreamSort.HOT, StreamFilter.ALL, null, false,
                StreamCursor.byScore(hotLast.hotScore(), hotLast.id()), 20);
        assertEquals(20, hotPage2.size());
        assertHotOrdered(hotPage2);
        assertTrue(hotLast.hotScore() > hotPage2.getFirst().hotScore()
                || (hotLast.hotScore() == hotPage2.getFirst().hotScore() && hotLast.id() > hotPage2.getFirst().id()));
        assertUsesCompositeIndexWithoutSort(capturingJdbc.explainLast(), "idx_forum_topic_board_hot", "HOT cursor page");

        // 2. SCORE: first page + keyset cursor page
        List<TopicRecord> scorePage1 = probed.listStream(BOARD_ID, StreamSort.SCORE, StreamFilter.ALL, null, false, null, 20);
        assertEquals(20, scorePage1.size());
        assertScoreOrdered(scorePage1);
        assertUsesCompositeIndexWithoutSort(capturingJdbc.explainLast(), "idx_forum_topic_board_score", "SCORE first page");

        TopicRecord scoreLast = scorePage1.getLast();
        List<TopicRecord> scorePage2 = probed.listStream(BOARD_ID, StreamSort.SCORE, StreamFilter.ALL, null, false,
                StreamCursor.byScore(scoreLast.scoreTotal(), scoreLast.id()), 20);
        assertEquals(20, scorePage2.size());
        assertScoreOrdered(scorePage2);
        assertTrue(scoreLast.scoreTotal() > scorePage2.getFirst().scoreTotal()
                || (scoreLast.scoreTotal() == scorePage2.getFirst().scoreTotal()
                && scoreLast.id() > scorePage2.getFirst().id()));
        assertUsesCompositeIndexWithoutSort(capturingJdbc.explainLast(), "idx_forum_topic_board_score", "SCORE cursor page");

        // 3. NEWEST: first page + keyset cursor page
        List<TopicRecord> newestPage1 = probed.listStream(BOARD_ID, StreamSort.NEWEST, StreamFilter.ALL, null, false, null, 20);
        assertEquals(20, newestPage1.size());
        assertNewestOrdered(newestPage1);
        assertUsesCompositeIndexWithoutSort(capturingJdbc.explainLast(), "idx_forum_topic_board_newest", "NEWEST first page");

        TopicRecord newestLast = newestPage1.getLast();
        List<TopicRecord> newestPage2 = probed.listStream(BOARD_ID, StreamSort.NEWEST, StreamFilter.ALL, null, false,
                StreamCursor.byTime(newestLast.createdAt(), newestLast.id()), 20);
        assertEquals(20, newestPage2.size());
        assertNewestOrdered(newestPage2);
        assertTrue(newestLast.createdAt().isAfter(newestPage2.getFirst().createdAt())
                || (newestLast.createdAt().equals(newestPage2.getFirst().createdAt())
                && newestLast.id() > newestPage2.getFirst().id()));
        assertUsesCompositeIndexWithoutSort(capturingJdbc.explainLast(), "idx_forum_topic_board_newest", "NEWEST cursor page");
    }

    private static void assertHotOrdered(List<TopicRecord> rows) {
        for (int i = 1; i < rows.size(); i++) {
            TopicRecord prev = rows.get(i - 1);
            TopicRecord curr = rows.get(i);
            assertEquals(BOARD_ID, curr.boardId());
            assertTrue(prev.hotScore() > curr.hotScore()
                    || (prev.hotScore() == curr.hotScore() && prev.id() > curr.id()));
        }
    }

    private static void assertScoreOrdered(List<TopicRecord> rows) {
        for (int i = 1; i < rows.size(); i++) {
            TopicRecord prev = rows.get(i - 1);
            TopicRecord curr = rows.get(i);
            assertEquals(BOARD_ID, curr.boardId());
            assertTrue(prev.scoreTotal() > curr.scoreTotal()
                    || (prev.scoreTotal() == curr.scoreTotal() && prev.id() > curr.id()));
        }
    }

    private static void assertNewestOrdered(List<TopicRecord> rows) {
        for (int i = 1; i < rows.size(); i++) {
            TopicRecord prev = rows.get(i - 1);
            TopicRecord curr = rows.get(i);
            assertEquals(BOARD_ID, curr.boardId());
            assertTrue(prev.createdAt().isAfter(curr.createdAt())
                    || (prev.createdAt().equals(curr.createdAt()) && prev.id() > curr.id()));
        }
    }

    private static void assertUsesCompositeIndexWithoutSort(String plan, String indexName, String label) {
        assertTrue(plan.contains("Index Scan") && plan.contains(indexName),
                "Expected " + label + " to use " + indexName + ":\n" + plan);
        assertFalse(plan.contains("Sort"),
                "Expected " + label + " to avoid Sort:\n" + plan);
    }

    private static final class CapturingNamedJdbc extends NamedParameterJdbcTemplate {
        private String lastSql;
        private SqlParameterSource lastParams;

        private CapturingNamedJdbc(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            return super.query(sql, paramSource, rowMapper);
        }

        @Override
        public <T> T queryForObject(String sql, SqlParameterSource paramSource, Class<T> requiredType) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            return super.queryForObject(sql, paramSource, requiredType);
        }

        private String explainLast() {
            List<String> lines = super.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + lastSql, lastParams, String.class);
            return String.join("\n", lines);
        }
    }

    private void cleanup() {
        jdbc.update("DELETE FROM forum.topic_tag WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id BETWEEN ? AND ?)",
                BOARD_ID, MAX_SEEDED_BOARD_ID);
        jdbc.update("DELETE FROM forum.tag WHERE id = ?", TAG_ID);
        jdbc.update("DELETE FROM forum.poll WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id BETWEEN ? AND ?)",
                BOARD_ID, MAX_SEEDED_BOARD_ID);
        jdbc.update("UPDATE forum.topic SET accepted_reply_id = NULL WHERE board_id BETWEEN ? AND ?",
                BOARD_ID, MAX_SEEDED_BOARD_ID);
        jdbc.update("DELETE FROM forum.reply WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id BETWEEN ? AND ?)",
                BOARD_ID, MAX_SEEDED_BOARD_ID);
        jdbc.update("DELETE FROM forum.board_follow WHERE board_id BETWEEN ? AND ?", BOARD_ID, MAX_SEEDED_BOARD_ID);
        jdbc.update("DELETE FROM forum.topic WHERE board_id BETWEEN ? AND ?", BOARD_ID, MAX_SEEDED_BOARD_ID);
        jdbc.update("DELETE FROM forum.board WHERE id BETWEEN ? AND ?", BOARD_ID, MAX_SEEDED_BOARD_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", AUTHOR_ID, FOLLOWER_ID, BANNED_AUTHOR_ID);
    }
}
