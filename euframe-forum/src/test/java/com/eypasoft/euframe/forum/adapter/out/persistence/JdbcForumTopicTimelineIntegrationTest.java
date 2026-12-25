package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.NewTopic;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 关注动态的帖子一侧，以及 published_at 的写入口径。
 *
 * <p>只能用真库测：keyset 上界、逐作者 LATERAL 归并、版块阅读权限全在 SQL 里。</p>
 */
class JdbcForumTopicTimelineIntegrationTest {
    private static final long PUBLIC_BOARD = 9_520_001L;
    private static final long SIGNIN_BOARD = 9_520_002L;
    private static final long VIP_BOARD = 9_520_003L;
    private static final long ALICE = 9_520_101L;
    private static final long BOB = 9_520_102L;
    private static final long STRANGER = 9_520_103L;
    private static final Instant T = Instant.parse("2026-08-01T10:00:00.123456Z");
    private static final ForumSearchViewer ANONYMOUS = ForumSearchViewer.anonymous();
    private static final ForumSearchViewer MEMBER = new ForumSearchViewer(9_520_200L, false, false);
    private static final ForumSearchViewer VIP = new ForumSearchViewer(9_520_201L, true, false);

    private JdbcTemplate jdbc;
    private JdbcForumTopicAdapter adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcForumTopicAdapter(new NamedParameterJdbcTemplate(dataSource), new JsoupForumContentSanitizer());
        cleanup();
        seedUser(ALICE);
        seedUser(BOB);
        seedUser(STRANGER);
        seedBoard(PUBLIC_BOARD, "timeline-public", "PUBLIC");
        seedBoard(SIGNIN_BOARD, "timeline-signin", "SIGNIN");
        seedBoard(VIP_BOARD, "timeline-vip", "VIP");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void publishingRecordsTheFirstPublicationTimeAndRestoringKeepsIt() {
        long direct = adapter.insertTopic(topic(ALICE, "PUBLISHED"));
        long draft = adapter.insertTopic(topic(ALICE, "DRAFT"));
        assertThat(publishedAt(direct)).isNotNull();
        assertThat(publishedAt(draft)).isNull();

        adapter.changeStatus(draft, Set.of("DRAFT"), "PUBLISHED");
        assertThat(publishedAt(draft)).isNotNull();

        // 回拨到一个固定时刻，才看得出「下架退回再恢复」有没有把它改成恢复的那一刻
        jdbc.update("UPDATE forum.topic SET published_at = ? WHERE id = ?", Timestamp.from(T), draft);
        adapter.changeStatus(draft, Set.of("PUBLISHED"), "REJECTED");
        adapter.changeStatus(draft, Set.of("REJECTED"), "PUBLISHED");
        assertThat(publishedAt(draft)).isEqualTo(T);
    }

    @Test
    void topicWriteLockExcludesConcurrentPublicationUntilCommit() throws Exception {
        long topicId = adapter.insertTopic(topic(ALICE, "DRAFT"));
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
        var locked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var editing = executor.submit(() -> transaction.execute(status -> {
                assertThat(adapter.findByIdForUpdate(topicId)).map(TopicRecord::status).contains("DRAFT");
                locked.countDown();
                try {
                    assertThat(release.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return true;
            }));
            try {
                assertThat(locked.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> transaction.execute(status -> {
                    jdbc.execute("SET LOCAL lock_timeout = '200ms'");
                    return adapter.changeStatus(topicId, Set.of("DRAFT"), "PUBLISHED");
                })).isInstanceOf(org.springframework.dao.DataAccessException.class)
                        .rootCause().isInstanceOfSatisfying(java.sql.SQLException.class,
                                failure -> assertThat(failure.getSQLState()).isEqualTo("55P03"));
            } finally {
                release.countDown();
            }
            assertThat(editing.get(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        }
        assertThat(adapter.changeStatus(topicId, Set.of("DRAFT"), "PUBLISHED")).contains("DRAFT");
    }

    @Test
    void thePreviewImageProjectionFollowsTheBodyOnCreateAndEdit() {
        long topicId = adapter.insertTopic(new NewTopic(PUBLIC_BOARD, ALICE, "DISCUSSION", "带图的帖子",
                "<p><img src=\"https://cdn.example/a.png\"></p><div data-hide=\"vip\"><img src=\"https://cdn.example/vip.png\"></div>",
                "", "PUBLISHED", "PUBLIC"));
        assertThat(adapter.findById(topicId).orElseThrow().previewImages()).containsExactly("https://cdn.example/a.png");

        adapter.updateContent(topicId, new com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort
                .TopicContentPatch(null, null, null, "<p>改成纯文字</p>", null, null));
        assertThat(adapter.findById(topicId).orElseThrow().previewImages()).isEmpty();

        // 只改标题不动正文：投影保持原样，不被顺手清空
        adapter.updateContent(topicId, new com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort
                .TopicContentPatch(null, null, null, "<img src=\"/api/v1/media/9001/content\">", null, null));
        adapter.updateContent(topicId, new com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort
                .TopicContentPatch(null, null, "新标题", null, null, null));
        assertThat(adapter.findById(topicId).orElseThrow().previewImages()).containsExactly("/api/v1/media/9001/content");
    }

    @Test
    void favoritedTopicIdsOnlyReportTheViewersOwnFavoritesAmongTheAskedIds() {
        long kept = seedTopic(PUBLIC_BOARD, ALICE, "PUBLISHED", T);
        long other = seedTopic(PUBLIC_BOARD, ALICE, "PUBLISHED", T);
        long notAsked = seedTopic(PUBLIC_BOARD, ALICE, "PUBLISHED", T);
        adapter.addFavorite(kept, BOB);
        adapter.addFavorite(notAsked, BOB);
        adapter.addFavorite(other, STRANGER);

        assertThat(adapter.findFavoritedTopicIds(BOB, List.of(kept, other))).containsExactly(kept);
    }

    @Test
    void aPublishedTopicCannotLackItsPublicationTime() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO forum.topic (board_id, author_id, title, content_html, status)
                VALUES (?, ?, '缺发布时间', '<p>正文</p>', 'PUBLISHED')
                """, PUBLIC_BOARD, ALICE)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void listsOnlyFollowedAuthorsPublishedTopicsNewestFirstWithExactBoundsAtTies() {
        long aliceFirst = seedTopic(PUBLIC_BOARD, ALICE, "PUBLISHED", T);
        long aliceSecond = seedTopic(PUBLIC_BOARD, ALICE, "PUBLISHED", T);
        long bob = seedTopic(PUBLIC_BOARD, BOB, "PUBLISHED", T.minusSeconds(1));
        seedTopic(PUBLIC_BOARD, STRANGER, "PUBLISHED", T.plusSeconds(1));
        seedTopic(PUBLIC_BOARD, ALICE, "REJECTED", T.plusSeconds(2));
        seedTopic(PUBLIC_BOARD, ALICE, "DRAFT", null);
        List<Long> followed = List.of(ALICE, BOB);

        assertThat(ids(adapter.listPublishedByAuthors(followed, null, 10, MEMBER)))
                .containsExactly(aliceSecond, aliceFirst, bob);
        assertThat(ids(adapter.listPublishedByAuthors(followed, TimelineBound.after(T, aliceSecond), 10, MEMBER)))
                .containsExactly(aliceFirst, bob);
        assertThat(ids(adapter.listPublishedByAuthors(followed, TimelineBound.atOrBefore(T), 10, MEMBER)))
                .containsExactly(aliceSecond, aliceFirst, bob);
        assertThat(ids(adapter.listPublishedByAuthors(followed, TimelineBound.before(T), 10, MEMBER)))
                .containsExactly(bob);
        assertThat(ids(adapter.listPublishedByAuthors(followed, null, 1, MEMBER)))
                .containsExactly(aliceSecond);
        assertThat(adapter.listPublishedByAuthors(followed, null, 1, MEMBER).getFirst().publishedAt()).isEqualTo(T);
    }

    @Test
    void topicsInRestrictedBoardsOnlyReachViewersAllowedIntoThem() {
        long signin = seedTopic(SIGNIN_BOARD, ALICE, "PUBLISHED", T);
        long vip = seedTopic(VIP_BOARD, ALICE, "PUBLISHED", T.minusSeconds(1));
        List<Long> followed = List.of(ALICE);

        assertThat(adapter.listPublishedByAuthors(followed, null, 10, ANONYMOUS)).isEmpty();
        assertThat(ids(adapter.listPublishedByAuthors(followed, null, 10, MEMBER))).containsExactly(signin);
        assertThat(ids(adapter.listPublishedByAuthors(followed, null, 10, VIP))).containsExactly(signin, vip);
    }

    @Test
    void relatedTopicsRankSharedLabelsAheadOfNewerUnrelatedBoardTopics() {
        long current = seedTopic(PUBLIC_BOARD, ALICE, "PUBLISHED", T);
        long olderSharedTag = seedTopic(PUBLIC_BOARD, BOB, "PUBLISHED", T.minusSeconds(120));
        long newerUnrelated = seedTopic(PUBLIC_BOARD, STRANGER, "PUBLISHED", T.plusSeconds(60));
        jdbc.update("UPDATE forum.topic SET last_reply_at = ? WHERE id = ?",
                Timestamp.from(T.minusSeconds(120)), olderSharedTag);
        jdbc.update("UPDATE forum.topic SET last_reply_at = ? WHERE id = ?",
                Timestamp.from(T.plusSeconds(60)), newerUnrelated);

        long tagId = jdbc.queryForObject("""
                INSERT INTO forum.tag (kind, name, created_by)
                VALUES ('TAG', '站点反馈测试-' || ?, ?)
                RETURNING id
                """, Long.class, current, ALICE);
        try {
            jdbc.update("INSERT INTO forum.topic_tag (topic_id, tag_id) VALUES (?, ?), (?, ?)",
                    current, tagId, olderSharedTag, tagId);

            assertThat(ids(adapter.listRelated(PUBLIC_BOARD, current, 5)))
                    .containsExactly(olderSharedTag, newerUnrelated);
        } finally {
            jdbc.update("DELETE FROM forum.topic_tag WHERE tag_id = ?", tagId);
            jdbc.update("DELETE FROM forum.tag WHERE id = ?", tagId);
        }
    }

    private static NewTopic topic(long authorId, String status) {
        return new NewTopic(PUBLIC_BOARD, authorId, "DISCUSSION", "时间线测试帖", "<p>正文</p>", "", status, "PUBLIC");
    }

    private static List<Long> ids(List<TopicRecord> rows) {
        return rows.stream().map(TopicRecord::id).toList();
    }

    private Instant publishedAt(long topicId) {
        Timestamp value = jdbc.queryForObject("SELECT published_at FROM forum.topic WHERE id = ?", Timestamp.class, topicId);
        return value == null ? null : value.toInstant();
    }

    private long seedTopic(long boardId, long authorId, String status, Instant publishedAt) {
        return jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, title, content_html, status, published_at)
                VALUES (?, ?, '时间线测试帖', '<p>正文</p>', ?, ?) RETURNING id
                """, Long.class, boardId, authorId, status, publishedAt == null ? null : Timestamp.from(publishedAt));
    }

    private void seedBoard(long id, String slug, String viewAccess) {
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status, view_access)
                VALUES (?, ?, '时间线测试版块', 0, 'ACTIVE', ?)
                """, id, slug, viewAccess);
    }

    private void seedUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "forum-timeline-" + id);
    }

    private void cleanup() {
        List<Long> boards = List.of(PUBLIC_BOARD, SIGNIN_BOARD, VIP_BOARD);
        for (long board : boards) {
            jdbc.update("DELETE FROM forum.topic_favorite WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", board);
            jdbc.update("DELETE FROM forum.topic WHERE board_id = ?", board);
            jdbc.update("DELETE FROM forum.board WHERE id = ?", board);
        }
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", ALICE, BOB, STRANGER);
    }
}
