package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplySort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.FavoriteRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamFilter;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamSort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 封禁作者的帖子与楼层在论坛 SQL 里的样子：帖子不进任何公开列表、搜索、收藏与主页计数；
 * 打开链接读得到帖子与楼层，但带着「作者不正常」的标记，由应用层换成屏蔽提示；解封后原样回来。
 *
 * <p>判定只有一处（AccountStandingSql），这里逐条走真实 SQL：哪条查询漏用、拼错都会在这里失败。</p>
 */
class JdbcForumBannedAuthorIntegrationTest {
    private static final long BOARD = 9_830_001L;
    private static final long AUTHOR = 9_830_101L;
    private static final long OTHER = 9_830_102L;
    private static final long COLLECTOR = 9_830_103L;
    private static final String KEYWORD = "bannedprobe";
    private static final Instant T = Instant.parse("2026-09-20T08:00:00Z");
    private static final ForumSearchViewer ANONYMOUS = ForumSearchViewer.anonymous();

    private JdbcTemplate jdbc;
    private JdbcForumTopicAdapter topics;
    private JdbcForumReplyAdapter replies;
    private JdbcForumTopicScoreAdapter scores;
    private long bannedTopic;
    private long bannedPinned;
    private long otherTopic;
    private long bannedFloor;
    private long otherFloor;
    private long bannedChild;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var named = new NamedParameterJdbcTemplate(dataSource);
        topics = new JdbcForumTopicAdapter(named, new JsoupForumContentSanitizer());
        replies = new JdbcForumReplyAdapter(named);
        scores = new JdbcForumTopicScoreAdapter(named);
        cleanup();
        for (long user : List.of(AUTHOR, OTHER, COLLECTOR)) seedUser(user);
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status)
                VALUES (?, 'banned-probe', '封禁测试版块', 0, 'ACTIVE')
                """, BOARD);

        bannedTopic = seedTopic(AUTHOR, "Banned " + KEYWORD, "NONE", T.plusSeconds(30));
        bannedPinned = seedTopic(AUTHOR, "Pinned " + KEYWORD, "GLOBAL", T.plusSeconds(20));
        otherTopic = seedTopic(OTHER, "Other " + KEYWORD, "NONE", T.plusSeconds(10));
        jdbc.update("UPDATE forum.topic SET score_total = 5 WHERE id = ?", bannedTopic);

        bannedFloor = seedFloor(otherTopic, AUTHOR, 1);
        otherFloor = seedFloor(otherTopic, OTHER, 2);
        bannedChild = jdbc.queryForObject("""
                INSERT INTO forum.reply (topic_id, author_id, parent_reply_id, content_html)
                VALUES (?, ?, ?, '<p>楼中楼</p>') RETURNING id
                """, Long.class, otherTopic, AUTHOR, otherFloor);

        for (long topic : List.of(bannedTopic, otherTopic)) {
            jdbc.update("INSERT INTO forum.topic_favorite (topic_id, user_id) VALUES (?, ?)", topic, COLLECTOR);
        }
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void listingsSearchFavoritesAndCountsLeaveOutABannedAuthorsTopics() {
        ban(AUTHOR);

        assertThat(ids(topics.listStream(BOARD, StreamSort.LATEST_REPLY, StreamFilter.ALL, null, false, null, 50)))
                .containsExactly(otherTopic);
        assertThat(ids(topics.listPinned(BOARD, StreamFilter.ALL, null, false))).doesNotContain(bannedPinned);
        assertThat(ids(topics.listRelated(BOARD, otherTopic, 10))).isEmpty();
        assertThat(topics.listByAuthor(AUTHOR, Set.of("PUBLISHED"), null, 20, ANONYMOUS)).isEmpty();
        assertThat(ids(topics.listPublishedByAuthors(List.of(AUTHOR, OTHER), null, 20, ANONYMOUS)))
                .containsExactly(otherTopic);
        assertThat(topics.listFavorites(COLLECTOR, null, 20, ANONYMOUS).stream().map(FavoriteRecord::topic).map(TopicRecord::id))
                .containsExactly(otherTopic);
        assertThat(topics.countFavoritesByUser(COLLECTOR)).isEqualTo(1);
        assertThat(topics.countPublishedByAuthor(AUTHOR)).isZero();
        assertThat(topics.countUserTopics(COLLECTOR, true))
                .isEqualTo(new com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.UserTopicCounts(0, 1));
        assertThat(topics.countUserTopics(AUTHOR, false))
                .isEqualTo(new com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.UserTopicCounts(0, 0));
        assertThat(ids(topics.searchPublished(KEYWORD, 0, 20, ANONYMOUS))).containsExactly(otherTopic);
        assertThat(topics.countPublishedByKeyword(KEYWORD, ANONYMOUS)).isEqualTo(1);
        assertThat(scores.sumByAuthor(AUTHOR)).isZero();
    }

    /** 打开链接读得到帖子和楼层（别人的回复要照常显示），但每一条都带着作者是否正常。 */
    @Test
    void topicsAndFloorsStillLoadByIdCarryingTheAuthorsStanding() {
        ban(AUTHOR);

        assertThat(topics.findById(bannedTopic).orElseThrow().authorInGoodStanding()).isFalse();
        assertThat(topics.findById(otherTopic).orElseThrow().authorInGoodStanding()).isTrue();
        List<ReplyRecord> floors = replies.listFloors(otherTopic, null, 20, ReplySort.OLDEST, null);
        assertThat(floors).extracting(ReplyRecord::id).containsExactly(bannedFloor, otherFloor);
        assertThat(floors).extracting(ReplyRecord::authorInGoodStanding).containsExactly(false, true);
        assertThat(replies.listChildren(List.of(otherFloor), 3)).extracting(ReplyRecord::authorInGoodStanding).containsExactly(false);
        assertThat(replies.listChildren(List.of(otherFloor), 0)).extracting(ReplyRecord::authorInGoodStanding).containsExactly(false);
        assertThat(replies.listChildrenPage(otherFloor, null, 20)).extracting(ReplyRecord::id).containsExactly(bannedChild);
        assertThat(replies.findPublishedById(bannedFloor).orElseThrow().authorInGoodStanding()).isFalse();
    }

    @Test
    void unbanningBringsTheTopicsBack() {
        ban(AUTHOR);
        jdbc.update("UPDATE identity.user_account SET status = 1 WHERE id = ?", AUTHOR);

        assertThat(ids(topics.listStream(BOARD, StreamSort.LATEST_REPLY, StreamFilter.ALL, null, false, null, 50)))
                .containsExactly(bannedTopic, otherTopic);
        assertThat(ids(topics.listPinned(BOARD, StreamFilter.ALL, null, false))).contains(bannedPinned);
        assertThat(topics.countPublishedByAuthor(AUTHOR)).isEqualTo(2);
        assertThat(topics.countFavoritesByUser(COLLECTOR)).isEqualTo(2);
        assertThat(topics.countUserTopics(AUTHOR, true))
                .isEqualTo(new com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.UserTopicCounts(2, 0));
        assertThat(topics.countUserTopics(COLLECTOR, true))
                .isEqualTo(new com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.UserTopicCounts(0, 2));
        assertThat(scores.sumByAuthor(AUTHOR)).isEqualTo(5);
        assertThat(replies.findPublishedById(bannedFloor).orElseThrow().authorInGoodStanding()).isTrue();
    }

    @Test
    void countUserTopicsRunsOneStatementAndSkipsFavoritesTableWhenDisabled() {
        java.util.List<String> executedSql = new java.util.ArrayList<>();
        javax.sql.DataSource raw = PostgresIntegrationDatabase.dataSource();
        javax.sql.DataSource recording = (javax.sql.DataSource) java.lang.reflect.Proxy.newProxyInstance(
                javax.sql.DataSource.class.getClassLoader(),
                new Class<?>[]{javax.sql.DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(raw, args);
                    if ("getConnection".equals(method.getName()) && result instanceof java.sql.Connection conn) {
                        return java.lang.reflect.Proxy.newProxyInstance(
                                java.sql.Connection.class.getClassLoader(),
                                new Class<?>[]{java.sql.Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName()) && cArgs != null && cArgs.length > 0 && cArgs[0] instanceof String sql) {
                                        executedSql.add(sql);
                                    }
                                    return cMethod.invoke(conn, cArgs);
                                });
                    }
                    return result;
                });
        var countingTopics = new JdbcForumTopicAdapter(new NamedParameterJdbcTemplate(recording), new JsoupForumContentSanitizer());

        var selfCounts = countingTopics.countUserTopics(COLLECTOR, true);
        assertThat(selfCounts.publishedCount()).isZero();
        assertThat(selfCounts.favoriteCount()).isEqualTo(2L);
        assertThat(executedSql).hasSize(1);
        assertThat(executedSql.getFirst()).contains("forum.topic_favorite");

        executedSql.clear();
        var publicCounts = countingTopics.countUserTopics(AUTHOR, false);
        assertThat(publicCounts.publishedCount()).isEqualTo(2L);
        assertThat(publicCounts.favoriteCount()).isZero();
        assertThat(executedSql).hasSize(1);
        assertThat(executedSql.getFirst()).doesNotContain("forum.topic_favorite");
    }

    private static List<Long> ids(List<TopicRecord> records) {
        return records.stream().map(TopicRecord::id).toList();
    }

    private void ban(long userId) {
        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", userId);
    }

    private long seedTopic(long authorId, String title, String pinnedScope, Instant lastReplyAt) {
        return jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, title, content_html, search_text, status, published_at,
                                         pinned_scope, last_reply_at)
                VALUES (?, ?, ?, '<p>正文</p>', '正文', 'PUBLISHED', ?, ?, ?) RETURNING id
                """, Long.class, BOARD, authorId, title, Timestamp.from(T), pinnedScope, Timestamp.from(lastReplyAt));
    }

    private long seedFloor(long topicId, long authorId, int floorNo) {
        return jdbc.queryForObject("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, content_html)
                VALUES (?, ?, ?, '<p>回复</p>') RETURNING id
                """, Long.class, topicId, authorId, floorNo);
    }

    private void seedUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "forum-banned-" + id);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM forum.topic_favorite WHERE user_id = ?", COLLECTOR);
        jdbc.update("DELETE FROM forum.reply WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?) AND parent_reply_id IS NOT NULL", BOARD);
        jdbc.update("DELETE FROM forum.reply WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", BOARD);
        jdbc.update("DELETE FROM forum.topic WHERE board_id = ?", BOARD);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", BOARD);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", AUTHOR, OTHER, COLLECTOR);
    }
}
