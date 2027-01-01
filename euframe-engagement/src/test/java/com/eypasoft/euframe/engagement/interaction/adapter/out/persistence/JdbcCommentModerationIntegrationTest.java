package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase.Status;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.eypasoft.euframe.common.exception.BusinessException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 评论管理在真实 PostgreSQL 上：删根评论连同回复、作品评论数只减原本可见的、重复删除不重复递减；
 * 列表按状态、关键词（通配符按字面匹配）、作品、作者筛选，已删除作品下的评论不列；删除信息只能落在已删除的评论上。
 */
class JdbcCommentModerationIntegrationTest {
    private static final long ARTICLE_ID = 9_410_001L;
    private static final long OTHER_ARTICLE_ID = 9_410_002L;
    private static final long AUTHOR_ID = 9_410_101L;
    private static final long REPLIER_ID = 9_410_102L;
    private static final long MODERATOR_ID = 9_410_103L;

    private JdbcTemplate jdbc;
    private JdbcInteractionPersistenceAdapter comments;
    private JdbcCommentModerationAdapter moderation;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        comments = new JdbcInteractionPersistenceAdapter(new NamedParameterJdbcTemplate(dataSource));
        moderation = new JdbcCommentModerationAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        for (long userId : List.of(AUTHOR_ID, REPLIER_ID, MODERATOR_ID)) {
            jdbc.update("""
                    INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                    """, userId, "moderation-" + userId);
        }
        for (long articleId : List.of(ARTICLE_ID, OTHER_ARTICLE_ID)) {
            jdbc.update("""
                    INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                    VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', ?, '', CURRENT_TIMESTAMP)
                    """, articleId, AUTHOR_ID, "作品 " + articleId);
            jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", articleId);
            jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", articleId);
        }
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void deletingARootCommentTakesItsRepliesAlongAndCountsOnlyWhatReadersCouldSee() {
        var root = comments.createComment(ARTICLE_ID, AUTHOR_ID, null, null, "根评论", "", List.of());
        var reply = comments.createComment(ARTICLE_ID, REPLIER_ID, root.id(), AUTHOR_ID, "回复一", "", List.of());
        var hidden = comments.createComment(ARTICLE_ID, REPLIER_ID, root.id(), AUTHOR_ID, "回复二", "", List.of());
        jdbc.update("UPDATE interaction.comment SET status = 'HIDDEN' WHERE id = ?", hidden.id());
        jdbc.update("UPDATE content.article_stat SET comment_count = 2 WHERE article_id = ?", ARTICLE_ID);

        var deleted = moderation.deleteThread(root.id(), MODERATOR_ID, "人身攻击");

        assertEquals(3, deleted.deleted());
        assertEquals(2, deleted.visible());
        assertEquals(0L, commentCount(ARTICLE_ID));
        assertEquals(List.of("DELETED", "DELETED", "DELETED"), jdbc.queryForList(
                "SELECT status FROM interaction.comment WHERE id IN (?, ?, ?)", String.class, root.id(), reply.id(), hidden.id()));
        assertEquals("人身攻击", jdbc.queryForObject(
                "SELECT delete_reason FROM interaction.comment WHERE id = ?", String.class, reply.id()));
        assertTrue(comments.findComments(ARTICLE_ID, AUTHOR_ID, null, 20, false).roots().isEmpty());

        // 再删一次什么也不动，评论数不会被减成负的
        var again = moderation.deleteThread(root.id(), MODERATOR_ID, "人身攻击");
        assertEquals(0, again.deleted());
        assertEquals(0L, commentCount(ARTICLE_ID));
    }

    @Test
    void replyCheckedBeforeDeletionCannotCommitAfterItsRootWasDeleted() throws Exception {
        var root = comments.createComment(ARTICLE_ID, AUTHOR_ID, null, null, "Root", "", List.of());
        var checked = new CountDownLatch(1);
        var deleted = new CountDownLatch(1);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource()));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var insertion = executor.submit(() -> tx.execute(status -> {
                assertTrue(comments.findVisibleComment(ARTICLE_ID, root.id()).isPresent());
                checked.countDown();
                try { assertTrue(deleted.await(10, TimeUnit.SECONDS)); }
                catch (InterruptedException exception) { throw new IllegalStateException(exception); }
                assertThrows(BusinessException.class, () -> comments.createComment(
                        ARTICLE_ID, REPLIER_ID, root.id(), AUTHOR_ID, "Late reply", "", List.of()));
                return null;
            }));
            assertTrue(checked.await(10, TimeUnit.SECONDS));
            tx.executeWithoutResult(status -> moderation.deleteThread(root.id(), MODERATOR_ID, "Concurrent moderation"));
            deleted.countDown();
            insertion.get(10, TimeUnit.SECONDS);
        }
        assertEquals(0L, commentCount(ARTICLE_ID));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM interaction.comment WHERE parent_id=?", Long.class, root.id()));
    }

    @Test
    void replyPreviewAndContinuationStayBoundedWithoutSkippingRows() {
        var root = comments.createComment(ARTICLE_ID, AUTHOR_ID, null, null, "Root", "", List.of());
        for (int index = 0; index < 25; index++) {
            comments.createComment(ARTICLE_ID, REPLIER_ID, root.id(), AUTHOR_ID, "Reply " + index, "", List.of());
        }
        var preview = comments.findComments(ARTICLE_ID, AUTHOR_ID, null, 1, false).roots().getFirst();
        assertEquals(3, preview.children().size());
        assertEquals(25, preview.childCount());
        var next = comments.findChildren(ARTICLE_ID, root.id(), AUTHOR_ID, preview.children().getLast().id(), 20);
        assertEquals(20, next.roots().size());
        assertTrue(next.hasMore());
        var last = comments.findChildren(ARTICLE_ID, root.id(), AUTHOR_ID, next.nextCursor(), 20);
        assertEquals(2, last.roots().size());
        assertTrue(!last.hasMore());
    }

    @Test
    void deletingAReplyLeavesTheRestOfTheThread() {
        var root = comments.createComment(ARTICLE_ID, AUTHOR_ID, null, null, "根评论", "", List.of());
        var reply = comments.createComment(ARTICLE_ID, REPLIER_ID, root.id(), AUTHOR_ID, "广告", "", List.of());

        var deleted = moderation.deleteThread(reply.id(), MODERATOR_ID, "广告");

        assertEquals(1, deleted.deleted());
        assertEquals(1L, commentCount(ARTICLE_ID));
        var row = moderation.findById(root.id()).orElseThrow();
        assertEquals(Status.VISIBLE, row.status());
        assertEquals(0, row.replyCount());
        var removed = moderation.findById(reply.id()).orElseThrow();
        assertEquals(Status.DELETED, removed.status());
        assertEquals(MODERATOR_ID, removed.deletedBy());
        assertEquals(root.id(), removed.parentId());
        assertEquals(AUTHOR_ID, removed.replyTarget().parentUserId());
        assertEquals(AUTHOR_ID, removed.replyTarget().replyToUserId());
        assertEquals("根评论", removed.replyTarget().parentExcerpt());
        assertEquals(Status.VISIBLE, removed.replyTarget().parentStatus());
    }

    @Test
    void filtersByStatusKeywordArticleAndAuthorNewestFirst() {
        var first = comments.createComment(ARTICLE_ID, AUTHOR_ID, null, null, "折扣 100% 真的", "", List.of());
        var second = comments.createComment(ARTICLE_ID, REPLIER_ID, null, null, "好看", "", List.of());
        var elsewhere = comments.createComment(OTHER_ARTICLE_ID, REPLIER_ID, null, null, "别处的评论", "", List.of());
        moderation.deleteThread(second.id(), MODERATOR_ID, "刷屏");

        assertEquals(List.of(elsewhere.id(), first.id()), ids(new ModerateCommentsUseCase.Query(null, null, null, null)));
        assertEquals(List.of(second.id()), ids(new ModerateCommentsUseCase.Query(null, null, null, Status.DELETED)));
        // % 按字面匹配，不是通配符
        assertEquals(List.of(first.id()), ids(new ModerateCommentsUseCase.Query("100%", null, null, null)));
        assertEquals(List.of(), ids(new ModerateCommentsUseCase.Query("1_0", null, null, null)));
        assertEquals(List.of(elsewhere.id()), ids(new ModerateCommentsUseCase.Query(null, OTHER_ARTICLE_ID, null, null)));
        assertEquals(List.of(first.id()), ids(new ModerateCommentsUseCase.Query(null, null, AUTHOR_ID, null)));
        assertEquals(2L, moderation.count(new ModerateCommentsUseCase.Query(null, null, null, null)));

        // 作品删了，它下面的评论不再出现在后台
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", OTHER_ARTICLE_ID);
        assertEquals(List.of(first.id()), ids(new ModerateCommentsUseCase.Query(null, null, null, null)));
        assertTrue(moderation.findById(elsewhere.id()).isEmpty());
    }

    @Test
    void onlyDeletedCommentsCarryDeletionDetails() {
        var comment = comments.createComment(ARTICLE_ID, AUTHOR_ID, null, null, "评论", "", List.of());

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE interaction.comment SET delete_reason = '误删' WHERE id = ?", comment.id()));
        moderation.deleteThread(comment.id(), MODERATOR_ID, "违规");
        // 删除人的账号没了，删除记录还在
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", MODERATOR_ID);
        var row = moderation.findById(comment.id()).orElseThrow();
        assertNull(row.deletedBy());
        assertEquals("违规", row.deleteReason());
    }

    @Test
    void paginatedModerationListPreservesOrderReplyCountsParentTargetsAndKeywordSearch() {
        var rootWithoutReplies = comments.createComment(ARTICLE_ID, AUTHOR_ID, null, null, "Alpha root solo", "", List.of());
        var rootWithReplies = comments.createComment(ARTICLE_ID, AUTHOR_ID, null, null, "Alpha root parent", "", List.of());
        var visibleReply = comments.createComment(ARTICLE_ID, REPLIER_ID, rootWithReplies.id(), AUTHOR_ID, "alpha child visible", "", List.of());
        var hiddenReply = comments.createComment(ARTICLE_ID, REPLIER_ID, rootWithReplies.id(), AUTHOR_ID, "alpha child hidden", "", List.of());
        var deletedReply = comments.createComment(ARTICLE_ID, REPLIER_ID, rootWithReplies.id(), AUTHOR_ID, "alpha child deleted", "", List.of());
        var otherArticleComment = comments.createComment(OTHER_ARTICLE_ID, REPLIER_ID, null, null, "Alpha on deleted article", "", List.of());

        jdbc.update("UPDATE interaction.comment SET status = 'HIDDEN' WHERE id = ?", hiddenReply.id());
        moderation.deleteThread(deletedReply.id(), MODERATOR_ID, "spam");
        // Fix identical timestamps on rootWithReplies and visibleReply to verify deterministic id DESC tie-breaking.
        jdbc.update("UPDATE interaction.comment SET created_at = TIMESTAMP WITH TIME ZONE '2026-01-01T00:00:01Z' WHERE id = ?", rootWithoutReplies.id());
        jdbc.update("UPDATE interaction.comment SET created_at = TIMESTAMP WITH TIME ZONE '2026-01-01T00:00:02Z' WHERE id IN (?, ?)",
                rootWithReplies.id(), visibleReply.id());
        jdbc.update("UPDATE interaction.comment SET created_at = TIMESTAMP WITH TIME ZONE '2026-01-01T00:00:03Z' WHERE id = ?", otherArticleComment.id());
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", OTHER_ARTICLE_ID);

        var query = new ModerateCommentsUseCase.Query(null, null, null, Status.VISIBLE);
        assertEquals(3L, moderation.count(query));

        var page1 = moderation.find(query, 0, 2);
        assertEquals(List.of(visibleReply.id(), rootWithReplies.id()), page1.stream().map(row -> row.id()).toList());

        var replyRow = page1.get(0);
        assertEquals(0, replyRow.replyCount());
        assertEquals(rootWithReplies.id(), replyRow.parentId());
        assertEquals(AUTHOR_ID, replyRow.replyTarget().parentUserId());
        assertEquals(AUTHOR_ID, replyRow.replyTarget().replyToUserId());
        assertEquals("Alpha root parent", replyRow.replyTarget().parentExcerpt());
        assertEquals(Status.VISIBLE, replyRow.replyTarget().parentStatus());

        var parentRow = page1.get(1);
        assertNull(parentRow.parentId());
        assertNull(parentRow.replyTarget());
        assertEquals(1, parentRow.replyCount());

        var page2 = moderation.find(query, 2, 2);
        assertEquals(List.of(rootWithoutReplies.id()), page2.stream().map(row -> row.id()).toList());
        assertNull(page2.getFirst().replyTarget());
        assertEquals(0, page2.getFirst().replyCount());

        var keywordQuery = new ModerateCommentsUseCase.Query("ALPHA", null, null, Status.VISIBLE);
        assertEquals(3L, moderation.count(keywordQuery));
        assertEquals(List.of(visibleReply.id(), rootWithReplies.id()),
                moderation.find(keywordQuery, 0, 2).stream().map(row -> row.id()).toList());
        assertEquals(List.of(rootWithoutReplies.id()),
                moderation.find(keywordQuery, 2, 2).stream().map(row -> row.id()).toList());
    }

    private List<Long> ids(ModerateCommentsUseCase.Query query) {
        return moderation.find(query, 0, 20).stream().map(row -> row.id()).toList();
    }

    private long commentCount(long articleId) {
        return jdbc.queryForObject("SELECT comment_count FROM content.article_stat WHERE article_id = ?", Long.class, articleId);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?)", ARTICLE_ID, OTHER_ARTICLE_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", AUTHOR_ID, REPLIER_ID, MODERATOR_ID);
    }
}
