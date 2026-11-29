package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamFilter;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamSort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    private static final long AUTHOR_ID = 9_500_101L;
    private static final long FOLLOWER_ID = 9_500_102L;

    private JdbcTemplate jdbc;
    private JdbcForumTopicAdapter adapter;
    private long plain;
    private long featured;
    private long question;
    private long solved;
    private long poll;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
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

    private void cleanup() {
        jdbc.update("DELETE FROM forum.poll WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", BOARD_ID);
        jdbc.update("UPDATE forum.topic SET accepted_reply_id = NULL WHERE board_id = ?", BOARD_ID);
        jdbc.update("DELETE FROM forum.reply WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", BOARD_ID);
        jdbc.update("DELETE FROM forum.board_follow WHERE board_id = ?", BOARD_ID);
        jdbc.update("DELETE FROM forum.topic WHERE board_id = ?", BOARD_ID);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", BOARD_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, FOLLOWER_ID);
    }
}
