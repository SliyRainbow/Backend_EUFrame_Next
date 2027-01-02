package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcInteractionPersistenceIntegrationTest {
    private static final long ARTICLE_ID = 9_400_001L;
    private static final long MAX_SEEDED_ARTICLE_ID = 9_400_006L;
    private static final long USER_ID = 9_400_101L;
    private static final long REPLY_USER_ID = 9_400_102L;
    private static final long BANNED_ROOT_USER_ID = 9_400_103L;
    private static final long GUEST_SYSTEM_USER_ID = 9_400_104L;

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcInteractionPersistenceAdapter persistence;

    private static CommentViewerPolicy.Audience audience() {
        return new CommentViewerPolicy.Audience(
                List.of("GENERAL", "TEEN"), List.of("VIDEO", "MUSIC", "GALLERY", "LITERATURE", "GAME"));
    }

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        persistence = new JdbcInteractionPersistenceAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        seedUser(USER_ID, "interaction-user-");
        seedUser(REPLY_USER_ID, "interaction-reply-");
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, published_at
                ) VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Interaction integration', '', CURRENT_TIMESTAMP)
                """, ARTICLE_ID, USER_ID);
        jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", ARTICLE_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void keepsLikesCommentsAndCountersIdempotent() {
        assertTrue(persistence.addArticleLike(ARTICLE_ID, USER_ID));
        assertFalse(persistence.addArticleLike(ARTICLE_ID, USER_ID));
        assertTrue(persistence.isArticleLiked(ARTICLE_ID, USER_ID));
        assertEquals(1L, count("like_count"));

        var root = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Root", "<p>Root</p>", List.of());
        var reply = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root.id(), USER_ID, "Reply", "<p>Reply</p>", List.of(USER_ID));
        assertEquals(2L, count("comment_count"));
        assertTrue(persistence.isUserInThread(ARTICLE_ID, root.id(), REPLY_USER_ID));

        assertTrue(persistence.addCommentLike(ARTICLE_ID, reply.id(), USER_ID));
        assertFalse(persistence.addCommentLike(ARTICLE_ID, reply.id(), USER_ID));
        var page = persistence.findComments(ARTICLE_ID, USER_ID, null, 20, false);
        assertEquals(1, page.roots().size());
        assertEquals(1, page.roots().getFirst().children().size());
        assertTrue(page.roots().getFirst().children().getFirst().liked());
        // 提及名单要能原样读回来（bigint[] ↔ List<Long>），前端靠它把 "@昵称" 高亮成链接
        assertEquals(List.of(), page.roots().getFirst().mentionUserIds());
        assertEquals(List.of(USER_ID), page.roots().getFirst().children().getFirst().mentionUserIds());
        assertEquals(List.of(USER_ID), reply.mentionUserIds());

        assertTrue(persistence.removeCommentLike(ARTICLE_ID, reply.id(), USER_ID));
        assertFalse(persistence.removeCommentLike(ARTICLE_ID, reply.id(), USER_ID));
        assertTrue(persistence.removeArticleLike(ARTICLE_ID, USER_ID));
        assertFalse(persistence.removeArticleLike(ARTICLE_ID, USER_ID));
        assertEquals(0L, count("like_count"));
    }

    @Test
    void firstLikeRepairsMissingStatisticsAndRemainsIdempotent() {
        jdbc.update("DELETE FROM content.article_stat WHERE article_id = ?", ARTICLE_ID);
        assertTrue(persistence.addArticleLike(ARTICLE_ID, USER_ID));
        assertEquals(1, count("like_count"));
        assertFalse(persistence.addArticleLike(ARTICLE_ID, USER_ID));
        assertEquals(1, count("like_count"));
    }

    @Test
    void likedArticleIdsOnlyReportTheViewersOwnLikesAmongTheAskedIds() {
        persistence.addArticleLike(ARTICLE_ID, USER_ID);

        assertEquals(java.util.Set.of(ARTICLE_ID), persistence.findLikedArticleIds(USER_ID, List.of(ARTICLE_ID, 1L)));
        assertEquals(java.util.Set.of(), persistence.findLikedArticleIds(REPLY_USER_ID, List.of(ARTICLE_ID)));
    }

    /**
     * 封禁账号的评论：楼层照留（别人对它的回复还要有着落），带着作者不正常的标记，由应用层换成屏蔽提示；
     * 也不再列在他的主页上。解封后原样回来。
     */
    @Test
    void marksCommentsOfBannedAccountsAndDropsThemFromTheirProfile() {
        var root = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, null, null, "Spam", "<p>Spam</p>", List.of());
        persistence.createComment(ARTICLE_ID, USER_ID, root.id(), REPLY_USER_ID, "Reply", "<p>Reply</p>", List.of());
        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", REPLY_USER_ID);

        var page = persistence.findComments(ARTICLE_ID, USER_ID, null, 20, false);
        assertEquals(1, page.roots().size());
        assertFalse(page.roots().getFirst().authorInGoodStanding());
        assertTrue(page.roots().getFirst().children().getFirst().authorInGoodStanding());
        assertFalse(persistence.findVisibleComment(ARTICLE_ID, root.id()).orElseThrow().authorInGoodStanding());
        assertEquals(0L, persistence.findUserComments(REPLY_USER_ID, 0, 20, audience()).total());

        jdbc.update("UPDATE identity.user_account SET status = 1 WHERE id = ?", REPLY_USER_ID);
        assertTrue(persistence.findComments(ARTICLE_ID, USER_ID, null, 20, false).roots().getFirst().authorInGoodStanding());
        assertEquals(1L, persistence.findUserComments(REPLY_USER_ID, 0, 20, audience()).total());
    }

    /** 作品作者被封禁后作品打不开了：评在下面的评论也不再列在评论者的主页上。 */
    @Test
    void dropsCommentsOnWorksOfBannedAuthorsFromTheCommentersProfile() {
        persistence.createComment(ARTICLE_ID, REPLY_USER_ID, null, null, "On a work", "", List.of());
        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", USER_ID);

        assertEquals(0L, persistence.findUserComments(REPLY_USER_ID, 0, 20, audience()).total());
    }

    @Test
    void readsOnlyVisibleCommentsFromPublishedArticlesForUserProfile() {
        persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Visible profile comment", "", List.of());
        var slice = persistence.findUserComments(USER_ID, 0, 20, audience());

        assertEquals(1L, slice.total());
        assertEquals(1, slice.items().size());
        assertEquals(ARTICLE_ID, slice.items().getFirst().articleId());
        assertEquals("Interaction integration", slice.items().getFirst().articleTitle());
        assertEquals("LITERATURE", slice.items().getFirst().articleType());
    }

    @Test
    void findUserCommentsHydratesDeferredRootRepliesAndSkipsCountOnlyOnShortFirstPages() {
        seedUser(BANNED_ROOT_USER_ID, "interaction-banned-root-");
        seedUser(GUEST_SYSTEM_USER_ID, "interaction-guest-root-");
        jdbc.update("UPDATE identity.user_account SET status = 2 WHERE id = ?", GUEST_SYSTEM_USER_ID);

        String longRootText = "A".repeat(130);
        var visibleRoot = persistence.createComment(ARTICLE_ID, USER_ID, null, null, longRootText, "", List.of());
        var hiddenRoot = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Hidden root", "", List.of());
        var bannedRoot = persistence.createComment(ARTICLE_ID, BANNED_ROOT_USER_ID, null, null, "Banned root", "", List.of());
        var guestRoot = persistence.createComment(ARTICLE_ID, GUEST_SYSTEM_USER_ID, null, null, "Guest root text", "", List.of());
        jdbc.update("UPDATE interaction.comment SET guest_author_name = '游客甲' WHERE id = ?", guestRoot.id());

        var topLevel = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, null, null, "Top level", "", List.of());
        var replyToVisible = persistence.createComment(
                ARTICLE_ID, REPLY_USER_ID, visibleRoot.id(), USER_ID, "Reply visible", "", List.of());
        var replyToHidden = persistence.createComment(
                ARTICLE_ID, REPLY_USER_ID, hiddenRoot.id(), USER_ID, "Reply hidden", "", List.of());
        var replyToBanned = persistence.createComment(
                ARTICLE_ID, REPLY_USER_ID, bannedRoot.id(), BANNED_ROOT_USER_ID, "Reply banned", "", List.of());
        var replyToGuest = persistence.createComment(
                ARTICLE_ID, REPLY_USER_ID, guestRoot.id(), null, "Reply guest", "", List.of());

        jdbc.update("UPDATE interaction.comment SET status = 'HIDDEN' WHERE id = ?", hiddenRoot.id());
        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", BANNED_ROOT_USER_ID);

        CapturingNamedJdbc capturingJdbc = new CapturingNamedJdbc(dataSource);
        JdbcInteractionPersistenceAdapter probed = new JdbcInteractionPersistenceAdapter(capturingJdbc);

        // Short first page skips COUNT(*) and returns exact hydrated fields
        capturingJdbc.resetCount();
        var shortFirst = probed.findUserComments(REPLY_USER_ID, 0, 10, audience());
        assertEquals(1, capturingJdbc.queryCount());
        assertEquals(4L, shortFirst.total());
        assertEquals(List.of(replyToGuest.id(), replyToBanned.id(), replyToVisible.id(), topLevel.id()),
                shortFirst.items().stream().map(r -> r.id()).toList());
        assertFalse(shortFirst.items().stream().anyMatch(r -> r.id() == replyToHidden.id()));

        var guestItem = shortFirst.items().get(0);
        assertEquals(GUEST_SYSTEM_USER_ID, guestItem.replyToUserId());
        assertEquals("游客甲", guestItem.guestReplyToName());
        assertEquals("Guest root text", guestItem.replyExcerpt());
        assertEquals(ARTICLE_ID, guestItem.articleId());
        assertEquals("Interaction integration", guestItem.articleTitle());
        assertEquals("LITERATURE", guestItem.articleType());

        var bannedItem = shortFirst.items().get(1);
        assertEquals(BANNED_ROOT_USER_ID, bannedItem.replyToUserId());
        assertNull(bannedItem.guestReplyToName());
        assertNull(bannedItem.replyExcerpt());

        var visibleItem = shortFirst.items().get(2);
        assertEquals(USER_ID, visibleItem.replyToUserId());
        assertNull(visibleItem.guestReplyToName());
        assertEquals("A".repeat(120), visibleItem.replyExcerpt());

        var topLevelItem = shortFirst.items().get(3);
        assertNull(topLevelItem.replyToUserId());
        assertNull(topLevelItem.guestReplyToName());
        assertNull(topLevelItem.replyExcerpt());

        // Full first page runs COUNT(*)
        capturingJdbc.resetCount();
        var page1 = probed.findUserComments(REPLY_USER_ID, 0, 2, audience());
        assertEquals(2, capturingJdbc.queryCount());
        assertEquals(4L, page1.total());
        assertEquals(List.of(replyToGuest.id(), replyToBanned.id()),
                page1.items().stream().map(r -> r.id()).toList());

        // Non-empty offset > 0 page runs COUNT(*)
        capturingJdbc.resetCount();
        var page2 = probed.findUserComments(REPLY_USER_ID, 2, 2, audience());
        assertEquals(2, capturingJdbc.queryCount());
        assertEquals(4L, page2.total());
        assertEquals(List.of(replyToVisible.id(), topLevel.id()),
                page2.items().stream().map(r -> r.id()).toList());

        // Empty offset > 0 page still runs COUNT(*)
        capturingJdbc.resetCount();
        var page3 = probed.findUserComments(REPLY_USER_ID, 4, 2, audience());
        assertEquals(2, capturingJdbc.queryCount());
        assertEquals(4L, page3.total());
        assertTrue(page3.items().isEmpty());
    }

    private long count(String column) {
        return jdbc.queryForObject(
                "SELECT " + column + " FROM content.article_stat WHERE article_id = ?",
                Long.class, ARTICLE_ID
        );
    }

    /**
     * 老站游客的评论挂在系统占位账号名下：占位账号没被封禁，内容照常显示；
     * 游客各自的署名是评论的属性——游客写的记作者名，回复游客的记被回复者的名字。
     */
    @Test
    void readsLegacyGuestNamesAndKeepsTheSystemAccountsCommentsVisible() {
        jdbc.update("UPDATE identity.user_account SET status = 2 WHERE id = ?", REPLY_USER_ID);
        var guestComment = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, null, null, "游客留言", "", List.of());
        var answer = persistence.createComment(ARTICLE_ID, USER_ID, guestComment.id(), REPLY_USER_ID, "回游客", "", List.of());
        jdbc.update("UPDATE interaction.comment SET guest_author_name='游客甲' WHERE id=?",
                guestComment.id());
        jdbc.update("UPDATE interaction.comment SET guest_reply_to_name='游客甲' WHERE id=?",
                answer.id());

        var root = persistence.findComments(ARTICLE_ID, USER_ID, null, 20, false).roots().getFirst();
        assertTrue(root.authorInGoodStanding());
        assertEquals("游客甲", root.guestAuthorName());
        assertNull(root.guestReplyToName());
        var reply = root.children().getFirst();
        assertTrue(reply.authorInGoodStanding());
        assertNull(reply.guestAuthorName());
        assertEquals("游客甲", reply.guestReplyToName());
        assertTrue(persistence.findVisibleComment(ARTICLE_ID, guestComment.id()).orElseThrow().authorInGoodStanding());
    }

    /** 作品评论只有两层（V72 的触发器守着）：绕过应用直接写进来的深层回复也不行，页面上它们根本显示不出来。 */
    @Test
    void refusesRepliesThatWouldHideBelowAnotherReply() {
        var root = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Root", "", List.of());
        var reply = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root.id(), USER_ID, "Reply", "", List.of());

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO interaction.comment (article_id, user_id, parent_id, content_text)
                VALUES (?, ?, ?, 'too deep')
                """, ARTICLE_ID, USER_ID, reply.id()));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE interaction.comment SET parent_id = ? WHERE id = ?", reply.id(), root.id()));
        assertEquals(1, persistence.findComments(ARTICLE_ID, USER_ID, null, 20, false).roots().getFirst().children().size());
    }

    @Test
    void pinsRootCommentAtomicallyReplacesPriorPinAndSortsPinnedFirstAcrossPagination() {
        var first = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "First", "<p>First</p>", List.of());
        var second = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, null, null, "Second", "<p>Second</p>", List.of());
        var third = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Third", "<p>Third</p>", List.of());
        var child = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, first.id(), USER_ID, "Child", "<p>Child</p>", List.of());
        persistence.addCommentLike(ARTICLE_ID, second.id(), USER_ID);

        var pinnedFirst = persistence.pinComment(ARTICLE_ID, first.id(), USER_ID).orElseThrow();
        assertTrue(pinnedFirst.pinned());
        assertEquals(1L, pinnedFirst.childCount());

        var latestAll = persistence.findComments(ARTICLE_ID, USER_ID, null, 20, false);
        assertEquals(List.of(first.id(), third.id(), second.id()),
                latestAll.roots().stream().map(r -> r.id()).toList());
        assertTrue(latestAll.roots().getFirst().pinned());

        var hotAll = persistence.findComments(ARTICLE_ID, USER_ID, null, 20, true);
        assertEquals(List.of(first.id(), second.id(), third.id()),
                hotAll.roots().stream().map(r -> r.id()).toList());

        // Keyset pagination must not skip or duplicate items across pinned -> unpinned boundary
        var latestPage1 = persistence.findComments(ARTICLE_ID, USER_ID, null, 1, false);
        assertEquals(List.of(first.id()), latestPage1.roots().stream().map(r -> r.id()).toList());
        assertTrue(latestPage1.hasMore());
        var latestPage2 = persistence.findComments(ARTICLE_ID, USER_ID, latestPage1.nextCursor(), 1, false);
        assertEquals(List.of(third.id()), latestPage2.roots().stream().map(r -> r.id()).toList());
        var latestPage3 = persistence.findComments(ARTICLE_ID, USER_ID, latestPage2.nextCursor(), 1, false);
        assertEquals(List.of(second.id()), latestPage3.roots().stream().map(r -> r.id()).toList());
        assertFalse(latestPage3.hasMore());

        var hotPage1 = persistence.findComments(ARTICLE_ID, USER_ID, null, 1, true);
        assertEquals(List.of(first.id()), hotPage1.roots().stream().map(r -> r.id()).toList());
        var hotPage2 = persistence.findComments(ARTICLE_ID, USER_ID, hotPage1.nextCursor(), 1, true);
        assertEquals(List.of(second.id()), hotPage2.roots().stream().map(r -> r.id()).toList());
        var hotPage3 = persistence.findComments(ARTICLE_ID, USER_ID, hotPage2.nextCursor(), 1, true);
        assertEquals(List.of(third.id()), hotPage3.roots().stream().map(r -> r.id()).toList());
        assertFalse(hotPage3.hasMore());

        // Atomic pin replacement: pinning third unpins first in one transaction
        var pinnedThird = persistence.pinComment(ARTICLE_ID, third.id(), USER_ID).orElseThrow();
        assertTrue(pinnedThird.pinned());
        assertFalse(jdbc.queryForObject("SELECT pinned FROM interaction.comment WHERE id = ?", Boolean.class, first.id()));
        assertEquals(List.of(third.id(), second.id(), first.id()),
                persistence.findComments(ARTICLE_ID, USER_ID, null, 20, false).roots().stream().map(r -> r.id()).toList());

        // Partial unique index prevents pinning a second root directly; check constraint prevents pinning child
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE interaction.comment SET pinned = true WHERE id = ?", second.id()));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE interaction.comment SET pinned = true WHERE id = ?", child.id()));

        // Unpinning returns comment to normal ordering
        var unpinnedThird = persistence.unpinComment(ARTICLE_ID, third.id(), USER_ID).orElseThrow();
        assertFalse(unpinnedThird.pinned());
        assertEquals(List.of(second.id(), third.id(), first.id()),
                persistence.findComments(ARTICLE_ID, USER_ID, null, 20, true).roots().stream().map(r -> r.id()).toList());
    }

    @Test
    void editsOwnCommentPreservingLikesChildRepliesAndSettingEditedAt() {
        var root = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Original", "<p>Original</p>", List.of());
        var child = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root.id(), USER_ID, "Reply", "<p>Reply</p>", List.of());
        persistence.addCommentLike(ARTICLE_ID, root.id(), USER_ID);
        assertNull(root.editedAt());

        var editedRoot = persistence.updateOwnComment(ARTICLE_ID, root.id(), USER_ID, "Updated", "<p>Updated</p>").orElseThrow();
        assertEquals("Updated", editedRoot.content());
        assertEquals("<p>Updated</p>", editedRoot.contentHtml());
        assertTrue(editedRoot.editedAt() != null);
        assertEquals(1L, editedRoot.likeCount());
        assertTrue(editedRoot.liked());
        assertEquals(1L, editedRoot.childCount());
        assertEquals(1, editedRoot.children().size());

        var editedChild = persistence.updateOwnComment(ARTICLE_ID, child.id(), REPLY_USER_ID, "Reply v2", "<p>Reply v2</p>").orElseThrow();
        assertEquals("Reply v2", editedChild.content());
        assertTrue(editedChild.editedAt() != null);
    }

    @Test
    void deletesOwnPinnedRootCommentClearingPinRemovingRepliesAndDecrementingOnlyVisibleCount() {
        var root = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Pinned root", "<p>Pinned root</p>", List.of());
        var visibleReply = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root.id(), USER_ID, "Visible reply", "", List.of());
        var hiddenReply = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root.id(), USER_ID, "Hidden reply", "", List.of());
        persistence.pinComment(ARTICLE_ID, root.id(), USER_ID).orElseThrow();
        jdbc.update("UPDATE interaction.comment SET status = 'HIDDEN' WHERE id = ?", hiddenReply.id());
        jdbc.update("UPDATE content.article_stat SET comment_count = 2 WHERE article_id = ?", ARTICLE_ID);

        int visibleRemoved = persistence.deleteOwnComment(ARTICLE_ID, root.id(), USER_ID);

        assertEquals(2, visibleRemoved);
        assertEquals(0L, count("comment_count"));
        assertEquals(List.of("DELETED", "DELETED", "DELETED"), jdbc.queryForList(
                "SELECT status FROM interaction.comment WHERE id IN (?, ?, ?)",
                String.class, root.id(), visibleReply.id(), hiddenReply.id()));
        assertFalse(jdbc.queryForObject("SELECT pinned FROM interaction.comment WHERE id = ?", Boolean.class, root.id()));
        assertNull(jdbc.queryForObject("SELECT pinned_at FROM interaction.comment WHERE id = ?", Object.class, root.id()));
        assertEquals("作者自行删除", jdbc.queryForObject(
                "SELECT delete_reason FROM interaction.comment WHERE id = ?", String.class, root.id()));
        assertEquals(USER_ID, jdbc.queryForObject(
                "SELECT deleted_by FROM interaction.comment WHERE id = ?", Long.class, visibleReply.id()));

        // Re-deleting an already deleted comment is a no-op
        assertEquals(0, persistence.deleteOwnComment(ARTICLE_ID, root.id(), USER_ID));
        assertEquals(0L, count("comment_count"));
    }

    @Test
    void usesPinnedRootListingIndexesInExplainAnalyzePlans() {
        for (long extraArticleId = ARTICLE_ID + 1; extraArticleId <= MAX_SEEDED_ARTICLE_ID; extraArticleId++) {
            jdbc.update("""
                    INSERT INTO content.article (
                        id, author_id, article_type, status, visibility, title, body_html, published_at
                    ) VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', ?, '', CURRENT_TIMESTAMP)
                    """, extraArticleId, USER_ID, "Interaction sibling " + extraArticleId);
            jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", extraArticleId);
            jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", extraArticleId);
        }

        List<Long> targetRootIds = jdbc.queryForList("""
                INSERT INTO interaction.comment (article_id, user_id, content_text, content_html, like_count, status)
                SELECT ?, ?, 'Root ' || g, '<p>Root ' || g || '</p>', (g * 7) % 29, 'VISIBLE'
                  FROM generate_series(1, 200) AS g
                RETURNING id
                """, Long.class, ARTICLE_ID, USER_ID);
        jdbc.update("""
                INSERT INTO interaction.comment (article_id, user_id, content_text, content_html, like_count, status)
                SELECT a.id, ?, 'Other ' || g.n, '<p>Other ' || g.n || '</p>', (g.n * 5) % 23, 'VISIBLE'
                  FROM generate_series(?, ?) AS a(id)
                 CROSS JOIN generate_series(1, 200) AS g(n)
                """, USER_ID, ARTICLE_ID + 1, MAX_SEEDED_ARTICLE_ID);
        jdbc.update("""
                INSERT INTO interaction.comment (article_id, user_id, parent_id, reply_to_user_id, content_text, content_html, status)
                SELECT ?, ?, ?, ?, 'Child ' || g, '<p>Child ' || g || '</p>', 'VISIBLE'
                  FROM generate_series(1, 200) AS g
                """, ARTICLE_ID, REPLY_USER_ID, targetRootIds.getFirst(), USER_ID);

        // Pin an older, low-like root comment so both LATEST and HOT must cross pinned=true -> pinned=false
        long pinnedId = targetRootIds.get(9);
        persistence.pinComment(ARTICLE_ID, pinnedId, USER_ID).orElseThrow();
        jdbc.execute("VACUUM ANALYZE interaction.comment");

        CapturingNamedJdbc capturingJdbc = new CapturingNamedJdbc(dataSource);
        JdbcInteractionPersistenceAdapter probed = new JdbcInteractionPersistenceAdapter(capturingJdbc);

        // 1. LATEST first page
        var latestPage1 = probed.findComments(ARTICLE_ID, USER_ID, null, 1, false);
        assertEquals(List.of(pinnedId), latestPage1.roots().stream().map(r -> r.id()).toList());
        assertTrue(latestPage1.roots().getFirst().pinned());
        assertTrue(latestPage1.hasMore());
        String latestFirstPlan = capturingJdbc.explainLast();
        assertTrue(latestFirstPlan.contains("Index Scan") && latestFirstPlan.contains("idx_comment_root_latest"),
                "Expected LATEST first page to use idx_comment_root_latest:\n" + latestFirstPlan);
        assertFalse(latestFirstPlan.contains("Sort"),
                "Expected LATEST first page to avoid Sort:\n" + latestFirstPlan);

        // 2. LATEST keyset cursor page across pinned -> unpinned boundary
        var latestPage2 = probed.findComments(ARTICLE_ID, USER_ID, latestPage1.nextCursor(), 20, false);
        assertEquals(20, latestPage2.roots().size());
        for (int i = 0; i < latestPage2.roots().size(); i++) {
            var current = latestPage2.roots().get(i);
            assertFalse(current.pinned());
            assertNotEquals(pinnedId, current.id());
            if (i > 0) {
                assertTrue(latestPage2.roots().get(i - 1).id() > current.id());
            }
        }
        String latestCursorPlan = capturingJdbc.explainLast();
        assertTrue(latestCursorPlan.contains("Index Scan") && latestCursorPlan.contains("idx_comment_root_latest"),
                "Expected LATEST cursor page to use idx_comment_root_latest:\n" + latestCursorPlan);
        assertFalse(latestCursorPlan.contains("Sort"),
                "Expected LATEST cursor page to avoid Sort:\n" + latestCursorPlan);

        // 3. HOT first page
        var hotPage1 = probed.findComments(ARTICLE_ID, USER_ID, null, 1, true);
        assertEquals(List.of(pinnedId), hotPage1.roots().stream().map(r -> r.id()).toList());
        assertTrue(hotPage1.roots().getFirst().pinned());
        assertTrue(hotPage1.hasMore());
        String hotFirstPlan = capturingJdbc.explainLast();
        assertTrue(hotFirstPlan.contains("Index Scan") && hotFirstPlan.contains("idx_comment_root_hot"),
                "Expected HOT first page to use idx_comment_root_hot:\n" + hotFirstPlan);
        assertFalse(hotFirstPlan.contains("Sort"),
                "Expected HOT first page to avoid Sort:\n" + hotFirstPlan);

        // 4. HOT keyset cursor page across pinned -> unpinned boundary
        var hotPage2 = probed.findComments(ARTICLE_ID, USER_ID, hotPage1.nextCursor(), 20, true);
        assertEquals(20, hotPage2.roots().size());
        for (int i = 0; i < hotPage2.roots().size(); i++) {
            var current = hotPage2.roots().get(i);
            assertFalse(current.pinned());
            assertNotEquals(pinnedId, current.id());
            if (i > 0) {
                var prev = hotPage2.roots().get(i - 1);
                assertTrue(prev.likeCount() > current.likeCount()
                        || (prev.likeCount() == current.likeCount() && prev.id() > current.id()));
            }
        }
        String hotCursorPlan = capturingJdbc.explainLast();
        assertTrue(hotCursorPlan.contains("Index Scan") && hotCursorPlan.contains("idx_comment_root_hot"),
                "Expected HOT cursor page to use idx_comment_root_hot:\n" + hotCursorPlan);
        assertFalse(hotCursorPlan.contains("Sort"),
                "Expected HOT cursor page to avoid Sort:\n" + hotCursorPlan);

        // 5. HOT keyset cursor page within unpinned comments
        var hotPage3 = probed.findComments(ARTICLE_ID, USER_ID, hotPage2.nextCursor(), 20, true);
        assertEquals(20, hotPage3.roots().size());
        var lastOfPage2 = hotPage2.roots().getLast();
        var firstOfPage3 = hotPage3.roots().getFirst();
        assertFalse(firstOfPage3.pinned());
        assertTrue(lastOfPage2.likeCount() > firstOfPage3.likeCount()
                || (lastOfPage2.likeCount() == firstOfPage3.likeCount() && lastOfPage2.id() > firstOfPage3.id()));
        String hotPage3Plan = capturingJdbc.explainLast();
        assertTrue(hotPage3Plan.contains("Index Scan") && hotPage3Plan.contains("idx_comment_root_hot"),
                "Expected HOT unpinned cursor page to use idx_comment_root_hot:\n" + hotPage3Plan);
        assertFalse(hotPage3Plan.contains("Sort"),
                "Expected HOT unpinned cursor page to avoid Sort:\n" + hotPage3Plan);
    }

    @Test
    void findCommentsUsesUnnestPreviewAndSkipsReplyCountQueryUnlessAnyRootHasThreeOrMoreReplies() {
        var root0 = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Root 0", "<p>Root 0</p>", List.of());

        var root1 = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Root 1", "<p>Root 1</p>", List.of());
        var r1a = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root1.id(), USER_ID, "R1a", "<p>R1a</p>", List.of());

        var root2 = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Root 2", "<p>Root 2</p>", List.of());
        var r2a = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root2.id(), USER_ID, "R2a", "<p>R2a</p>", List.of());
        var r2b = persistence.createComment(ARTICLE_ID, USER_ID, root2.id(), REPLY_USER_ID, "R2b", "<p>R2b</p>", List.of());

        RecordingNamedJdbc recordingJdbc = new RecordingNamedJdbc(dataSource);
        JdbcInteractionPersistenceAdapter probed = new JdbcInteractionPersistenceAdapter(recordingJdbc);

        // 1. All roots have 0, 1, or 2 replies -> Query 3 (COUNT(*)) is skipped
        recordingJdbc.clear();
        var smallSlice = probed.findComments(ARTICLE_ID, USER_ID, null, 10, false);
        assertEquals(2, recordingJdbc.queries().size());
        String previewSql = recordingJdbc.queries().get(1).sql();
        assertTrue(previewSql.contains("unnest(CAST(ARRAY[:rootIds] AS bigint[])) AS root(id)"),
                "Expected preview query to use unnest:\n" + previewSql);
        assertFalse(previewSql.contains("FROM interaction.comment root"),
                "Expected preview query not to self-join interaction.comment root:\n" + previewSql);
        assertFalse(recordingJdbc.queries().stream().anyMatch(q -> q.sql().toLowerCase().contains("count(*)")),
                "Expected COUNT(*) query to be skipped when all roots have < 3 replies");

        assertFalse(smallSlice.hasMore());
        assertNull(smallSlice.nextCursor());
        assertEquals(List.of(root2.id(), root1.id(), root0.id()),
                smallSlice.roots().stream().map(r -> r.id()).toList());
        var smallById = smallSlice.roots().stream().collect(Collectors.toMap(r -> r.id(), Function.identity()));
        assertEquals(0L, smallById.get(root0.id()).childCount());
        assertEquals(List.of(), smallById.get(root0.id()).children());
        assertEquals(1L, smallById.get(root1.id()).childCount());
        assertEquals(List.of(r1a.id()), smallById.get(root1.id()).children().stream().map(r -> r.id()).toList());
        assertEquals(2L, smallById.get(root2.id()).childCount());
        assertEquals(List.of(r2a.id(), r2b.id()), smallById.get(root2.id()).children().stream().map(r -> r.id()).toList());

        // 2. Add roots with 3 and 5 replies -> Query 3 runs only for overflow roots
        var root3 = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Root 3", "<p>Root 3</p>", List.of());
        var r3a = persistence.createComment(ARTICLE_ID, USER_ID, root3.id(), USER_ID, "R3a", "<p>R3a</p>", List.of());
        var r3b = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root3.id(), USER_ID, "R3b", "<p>R3b</p>", List.of());
        var r3c = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root3.id(), USER_ID, "R3c", "<p>R3c</p>", List.of());

        var root5 = persistence.createComment(ARTICLE_ID, USER_ID, null, null, "Root 5", "<p>Root 5</p>", List.of());
        var r5a = persistence.createComment(ARTICLE_ID, USER_ID, root5.id(), USER_ID, "R5a", "<p>R5a</p>", List.of());
        var r5b = persistence.createComment(ARTICLE_ID, USER_ID, root5.id(), USER_ID, "R5b", "<p>R5b</p>", List.of());
        var r5c = persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root5.id(), USER_ID, "R5c", "<p>R5c</p>", List.of());
        persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root5.id(), USER_ID, "R5d", "<p>R5d</p>", List.of());
        persistence.createComment(ARTICLE_ID, REPLY_USER_ID, root5.id(), USER_ID, "R5e", "<p>R5e</p>", List.of());

        recordingJdbc.clear();
        var mixedSlice = probed.findComments(ARTICLE_ID, USER_ID, null, 10, false);
        assertEquals(3, recordingJdbc.queries().size());
        RecordedQuery countQuery = recordingJdbc.queries().get(2);
        assertTrue(countQuery.sql().contains("parent_id IN (:overflowRootIds)"),
                "Expected COUNT(*) query to filter by :overflowRootIds:\n" + countQuery.sql());
        assertEquals(List.of(root5.id(), root3.id()), countQuery.params().getValue("overflowRootIds"));

        Map<Long, ?> mixedById = mixedSlice.roots().stream().collect(Collectors.toMap(r -> r.id(), Function.identity()));
        assertEquals(5, mixedById.size());
        var loaded5 = mixedSlice.roots().get(0);
        var loaded3 = mixedSlice.roots().get(1);
        var loaded2 = mixedSlice.roots().get(2);
        var loaded1 = mixedSlice.roots().get(3);
        var loaded0 = mixedSlice.roots().get(4);
        assertEquals(root5.id(), loaded5.id());
        assertEquals(5L, loaded5.childCount());
        assertEquals(List.of(r5a.id(), r5b.id(), r5c.id()), loaded5.children().stream().map(r -> r.id()).toList());
        assertEquals(root3.id(), loaded3.id());
        assertEquals(3L, loaded3.childCount());
        assertEquals(List.of(r3a.id(), r3b.id(), r3c.id()), loaded3.children().stream().map(r -> r.id()).toList());
        assertEquals(root2.id(), loaded2.id());
        assertEquals(2L, loaded2.childCount());
        assertEquals(List.of(r2a.id(), r2b.id()), loaded2.children().stream().map(r -> r.id()).toList());
        assertEquals(root1.id(), loaded1.id());
        assertEquals(1L, loaded1.childCount());
        assertEquals(List.of(r1a.id()), loaded1.children().stream().map(r -> r.id()).toList());
        assertEquals(root0.id(), loaded0.id());
        assertEquals(0L, loaded0.childCount());
        assertEquals(List.of(), loaded0.children());

        // 3. Pagination across pages: overflow page runs 3 queries, subsequent non-overflow page skips Query 3
        recordingJdbc.clear();
        var page1 = probed.findComments(ARTICLE_ID, USER_ID, null, 2, false);
        assertEquals(3, recordingJdbc.queries().size());
        assertTrue(page1.hasMore());
        assertEquals(root3.id(), page1.nextCursor());
        assertEquals(List.of(root5.id(), root3.id()), page1.roots().stream().map(r -> r.id()).toList());

        recordingJdbc.clear();
        var page2 = probed.findComments(ARTICLE_ID, USER_ID, page1.nextCursor(), 3, false);
        assertEquals(2, recordingJdbc.queries().size());
        assertFalse(page2.hasMore());
        assertNull(page2.nextCursor());
        assertEquals(List.of(root2.id(), root1.id(), root0.id()), page2.roots().stream().map(r -> r.id()).toList());

        // 4. Blocked-author filtering reduces visible replies below 3 -> Query 3 is skipped
        recordingJdbc.clear();
        var filteredSlice = probed.findComments(ARTICLE_ID, USER_ID, null, 10, false, Set.of(REPLY_USER_ID));
        assertEquals(2, recordingJdbc.queries().size());
        var filteredById = filteredSlice.roots().stream().collect(Collectors.toMap(r -> r.id(), Function.identity()));
        assertEquals(2L, filteredById.get(root5.id()).childCount());
        assertEquals(List.of(r5a.id(), r5b.id()), filteredById.get(root5.id()).children().stream().map(r -> r.id()).toList());
        assertEquals(1L, filteredById.get(root3.id()).childCount());
        assertEquals(List.of(r3a.id()), filteredById.get(root3.id()).children().stream().map(r -> r.id()).toList());
        assertEquals(1L, filteredById.get(root2.id()).childCount());
        assertEquals(List.of(r2b.id()), filteredById.get(root2.id()).children().stream().map(r -> r.id()).toList());
        assertEquals(0L, filteredById.get(root1.id()).childCount());
        assertEquals(List.of(), filteredById.get(root1.id()).children());
    }

    private record RecordedQuery(String sql, SqlParameterSource params) { }

    private static final class RecordingNamedJdbc extends NamedParameterJdbcTemplate {
        private final List<RecordedQuery> queries = new ArrayList<>();

        private RecordingNamedJdbc(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
            queries.add(new RecordedQuery(sql, paramSource));
            return super.query(sql, paramSource, rowMapper);
        }

        @Override
        public <T> T query(String sql, SqlParameterSource paramSource, ResultSetExtractor<T> rse) {
            queries.add(new RecordedQuery(sql, paramSource));
            return super.query(sql, paramSource, rse);
        }

        @Override
        public <T> T queryForObject(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
            queries.add(new RecordedQuery(sql, paramSource));
            return super.queryForObject(sql, paramSource, rowMapper);
        }

        private void clear() {
            queries.clear();
        }

        private List<RecordedQuery> queries() {
            return List.copyOf(queries);
        }
    }

    private static final class CapturingNamedJdbc extends NamedParameterJdbcTemplate {
        private String lastSql;
        private SqlParameterSource lastParams;
        private int queryCount;

        private CapturingNamedJdbc(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            this.queryCount++;
            return super.query(sql, paramSource, rowMapper);
        }

        @Override
        public <T> T queryForObject(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            this.queryCount++;
            return super.queryForObject(sql, paramSource, rowMapper);
        }

        private void resetCount() {
            this.queryCount = 0;
        }

        private int queryCount() {
            return queryCount;
        }

        private String explainLast() {
            List<String> lines = super.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + lastSql, lastParams, String.class);
            return String.join("\n", lines);
        }
    }

    private void seedUser(long userId, String prefix) {
        String username = prefix + userId;
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, userId, username);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id BETWEEN ? AND ?", ARTICLE_ID, MAX_SEEDED_ARTICLE_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?, ?)",
                USER_ID, REPLY_USER_ID, BANNED_ROOT_USER_ID, GUEST_SYSTEM_USER_ID);
    }
}
