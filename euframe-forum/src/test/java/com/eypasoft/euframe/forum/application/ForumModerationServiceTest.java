package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.api.ManageForumUseCase;
import com.eypasoft.euframe.forum.api.ManageForumUseCase.ReviewDecision;
import com.eypasoft.euframe.forum.api.ManageForumUseCase.TopicModeration;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumRevisionImagePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicHistoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 管理端处置：状态迁移的合法起点、审计落库、审核结果回传作者。 */
class ForumModerationServiceTest {

    private static final long TOPIC_ID = 42L;
    private static final long AUTHOR_ID = 7L;
    private static final long OPERATOR_ID = 99L;

    private ForumBoardPersistencePort boards;
    private ForumTopicPersistencePort topics;
    private ForumReplyPersistencePort replies;
    private ForumModerationAuditPort audit;
    private ForumTopicHistoryPort history;
    private ForumAuthorDirectoryPort authors;
    private ForumGrowthPort growth;
    private ForumNotificationPort notifications;
    private ForumModerationService service;
    private ForumRevisionImagePort revisionImages;

    @BeforeEach
    void setUp() {
        boards = mock(ForumBoardPersistencePort.class);
        topics = mock(ForumTopicPersistencePort.class);
        replies = mock(ForumReplyPersistencePort.class);
        audit = mock(ForumModerationAuditPort.class);
        history = mock(ForumTopicHistoryPort.class);
        authors = mock(ForumAuthorDirectoryPort.class);
        growth = mock(ForumGrowthPort.class);
        notifications = mock(ForumNotificationPort.class);
        when(authors.findByIds(any())).thenReturn(Map.of());
        revisionImages = mock(ForumRevisionImagePort.class);
        service = new ForumModerationService(boards, topics, mock(ForumTagPersistencePort.class), replies, audit, history,
                authors, new JsoupForumContentSanitizer(), growth, notifications,
                new ForumMentionNotifier(authors, notifications), revisionImages);
    }

    @Test
    void topicHistoryExcludesDraftsAndUnresolvableTopics() {
        when(topics.findStatus(TOPIC_ID)).thenReturn(Optional.of("DRAFT")).thenReturn(Optional.empty());
        assertEquals(404, assertThrows(BusinessException.class, () -> service.listTopicHistory(TOPIC_ID, 1, 10)).getStatus());
        assertEquals(404, assertThrows(BusinessException.class, () -> service.listTopicHistory(TOPIC_ID, 1, 10)).getStatus());
        verifyNoInteractions(history);
    }

    @Test
    void topicHistoryIncludesDeletedTopicsAndResolvesOperatorsInOneBatch() {
        when(topics.findStatus(TOPIC_ID)).thenReturn(Optional.of("DELETED"));
        when(history.countTopicEvents(TOPIC_ID)).thenReturn(12L);
        when(history.listTopicEvents(TOPIC_ID, 10L, 10)).thenReturn(List.of(
                new ForumTopicHistoryPort.TopicEvent(2L, OPERATOR_ID, "REVISE", "补充来源", Instant.EPOCH),
                new ForumTopicHistoryPort.TopicEvent(1L, AUTHOR_ID, "APPROVE", "", Instant.EPOCH)));
        var page = service.listTopicHistory(TOPIC_ID, 2, 10);
        assertEquals(12L, page.totalElements());
        assertEquals("补充来源", page.content().getFirst().detail());
        verify(authors).findByIds(Set.of(OPERATOR_ID, AUTHOR_ID));
    }

    @Test
    void publishedRepliesInCommentManagementOmitDeletedParentContent() {
        var row = new ForumReplyPersistencePort.AdminReplyRecord(
                301L, TOPIC_ID, "讨论", "art", "创作交流", AUTHOR_ID, 201L, null, 3, 77L,
                "<p>已删除</p>", "DELETED", null, "<p>回复</p>", "PUBLISHED", 0L, 0L,
                false, false, Instant.EPOCH, null, null, null);
        when(replies.pageForAdmin("PUBLISHED", TOPIC_ID, null, null, 0, 20)).thenReturn(List.of(row));
        var page = service.listReplies("PUBLISHED", TOPIC_ID, null, null, 1, 20);
        assertEquals(1L, page.totalElements());
        var result = page.content().getFirst();
        assertEquals("回复", result.content());
        assertNull(result.parentExcerpt());
        verify(replies, never()).countForAdmin(any(), any(), any(), any());
    }

    // ---------- 审核 ----------

    @Test
    void approvingAPendingTopicPublishesAwardsPointsAndNotifiesTheAuthor() {
        stubTopic("PENDING");
        when(topics.changeStatus(TOPIC_ID, Set.of("PENDING"), "PUBLISHED")).thenReturn(Optional.of("PENDING"));

        service.reviewTopic(TOPIC_ID, ReviewDecision.APPROVE, "内容合规", OPERATOR_ID);

        verify(topics).changeStatus(TOPIC_ID, Set.of("PENDING"), "PUBLISHED");
        verify(growth).fireTask(AUTHOR_ID, ForumGrowthPort.TASK_POST);
        verify(audit).append("TOPIC", TOPIC_ID, OPERATOR_ID, "APPROVE", "内容合规");

        ForumNotification sent = captureNotification();
        assertEquals(AUTHOR_ID, sent.recipientId());
        assertEquals(ForumNotificationPort.TYPE_TOPIC_APPROVED, sent.type());
    }

    @Test
    void rejectingAPendingTopicNotifiesTheAuthorWithTheReasonAndAwardsNothing() {
        stubTopic("PENDING");
        when(topics.changeStatus(TOPIC_ID, Set.of("PENDING"), "REJECTED")).thenReturn(Optional.of("PENDING"));

        service.reviewTopic(TOPIC_ID, ReviewDecision.REJECT, "含广告", OPERATOR_ID);

        verify(audit).append("TOPIC", TOPIC_ID, OPERATOR_ID, "REJECT", "含广告");
        verifyNoInteractions(growth);

        ForumNotification sent = captureNotification();
        assertEquals(ForumNotificationPort.TYPE_TOPIC_REJECTED, sent.type());
        assertEquals("含广告", sent.payload().get("reason"));
    }

    @Test
    void refusesToReviewATopicThatIsNotPending() {
        stubTopic("PUBLISHED");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.reviewTopic(TOPIC_ID, ReviewDecision.APPROVE, null, OPERATOR_ID));

        assertEquals(400, error.getStatus());
        verify(topics, never()).changeStatus(anyLong(), any(), anyString());
        verifyNoInteractions(audit, notifications);
    }

    // ---------- 下架退回 / 原地修订 / 恢复 / 删除 ----------

    @Test
    void takeDownRequiresReasonTransitionsPublishedToRejectedAndNotifiesAuthor() {
        stubTopic("PUBLISHED");
        assertThrows(BusinessException.class, () -> service.takeDownTopic(TOPIC_ID, "   ", OPERATOR_ID));
        verifyNoInteractions(audit, notifications);

        when(topics.changeStatus(TOPIC_ID, Set.of("PUBLISHED"), "REJECTED")).thenReturn(Optional.of("PUBLISHED"));
        service.takeDownTopic(TOPIC_ID, "请补充授权来源说明", OPERATOR_ID);

        verify(topics).changeStatus(TOPIC_ID, Set.of("PUBLISHED"), "REJECTED");
        verify(audit).append("TOPIC", TOPIC_ID, OPERATOR_ID, "TAKE_DOWN", "请补充授权来源说明");
        ArgumentCaptor<ForumNotificationPort.ForumNotification> notice =
                ArgumentCaptor.forClass(ForumNotificationPort.ForumNotification.class);
        verify(notifications).publish(notice.capture());
        assertEquals(ForumNotificationPort.TYPE_TOPIC_REJECTED, notice.getValue().type());
        assertEquals("请补充授权来源说明", notice.getValue().payload().get("reason"));
    }

    @Test
    void takeDownOnlyAcceptsPublishedTopics() {
        stubTopic("REJECTED");
        when(topics.changeStatus(TOPIC_ID, Set.of("PUBLISHED"), "REJECTED")).thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> service.takeDownTopic(TOPIC_ID, "违规", OPERATOR_ID));
        verifyNoInteractions(audit, notifications);
    }

    @Test
    void revisionMediaUsesTheSameTopicStatusRulesAsRevision() {
        assertThrows(BusinessException.class, () -> service.requireRevisableTopic(TOPIC_ID));
        for (String status : List.of("DRAFT", "DELETED")) {
            when(topics.findStatus(TOPIC_ID)).thenReturn(Optional.of(status));
            assertThrows(BusinessException.class, () -> service.requireRevisableTopic(TOPIC_ID));
        }
        for (String status : List.of("PENDING", "PUBLISHED", "REJECTED")) {
            when(topics.findStatus(TOPIC_ID)).thenReturn(Optional.of(status));
            service.requireRevisableTopic(TOPIC_ID);
        }
        verify(topics, never()).findById(anyLong());
    }

    @Test
    void revisionPreservesSiteImageUrlsInCoverAndSanitizedContent() {
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(topic("PUBLISHED", null)));
        String cover = "/api/v1/media/1001/content";
        String body = "<p>图示<img src='/api/v1/media/1002/content' alt='' loading='lazy'></p>";
        service.reviseTopic(TOPIC_ID, new ManageForumUseCase.TopicRevision(
                "更新配图", body, cover, "PUBLIC", null, List.of(), "替换插图及封面"
        ), OPERATOR_ID);

        verify(revisionImages).requireNewImages(OPERATOR_ID, Set.of(1001L, 1002L));
        var patch = ArgumentCaptor.forClass(ForumTopicPersistencePort.TopicContentPatch.class);
        verify(topics).updateContent(eq(TOPIC_ID), patch.capture());
        assertEquals(cover, patch.getValue().coverImage());
        assertEquals(List.of("/api/v1/media/1002/content"),
                new JsoupForumContentSanitizer().previewImages(patch.getValue().contentHtml(), 4));
    }

    @Test
    void reviseUpdatesTopicContentAndWritesAuditWithoutChangingStatus() {
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(topic("REJECTED", null)));

        service.reviseTopic(TOPIC_ID, new ManageForumUseCase.TopicRevision(
                "修正后的标题", "<p>修正后的正文</p>", "", "PUBLIC", null, List.of(), "修正标题错别字"
        ), OPERATOR_ID);

        verify(topics).updateContent(eq(TOPIC_ID), any());
        verify(topics, never()).changeStatus(anyLong(), any(), anyString());
        verify(audit).append("TOPIC", TOPIC_ID, OPERATOR_ID, "REVISE", "修正标题错别字");
    }

    @Test
    void restoreBringsBackBothTakenDownAndRecycledTopics() {
        stubTopic("DELETED");
        when(topics.changeStatus(TOPIC_ID, Set.of("REJECTED", "DELETED"), "PUBLISHED"))
                .thenReturn(Optional.of("DELETED"));

        service.restoreTopic(TOPIC_ID, OPERATOR_ID);

        verify(topics).changeStatus(TOPIC_ID, Set.of("REJECTED", "DELETED"), "PUBLISHED");
        verify(audit).append("TOPIC", TOPIC_ID, OPERATOR_ID, "RESTORE", "");
    }

    @Test
    void adminDeleteNeverTouchesAuthorDrafts() {
        stubTopic("PUBLISHED");
        when(topics.changeStatus(eq(TOPIC_ID), any(), eq("DELETED"))).thenReturn(Optional.of("PUBLISHED"));

        service.deleteTopic(TOPIC_ID, "违规", OPERATOR_ID);

        ArgumentCaptor<java.util.Collection<String>> captor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(topics).changeStatus(eq(TOPIC_ID), captor.capture(), eq("DELETED"));
        assertEquals(false, captor.getValue().contains("DRAFT"), "草稿是作者私有物，管理端删除不应覆盖");
    }

    // ---------- 置顶 / 精华 / 锁定 ----------

    @Test
    void rejectsAnUnknownPinScope() {
        stubTopic("PUBLISHED");
        TopicModeration command = new TopicModeration("EVERYWHERE", null, null);

        assertThrows(BusinessException.class, () -> service.moderateTopic(TOPIC_ID, command, OPERATOR_ID));
        verify(topics, never()).updateModerationFlags(anyLong(), any(), any(), any());
    }

    @Test
    void rejectsAModerationCallThatChangesNothing() {
        stubTopic("PUBLISHED");
        TopicModeration empty = new TopicModeration(null, null, null);

        assertThrows(BusinessException.class, () -> service.moderateTopic(TOPIC_ID, empty, OPERATOR_ID));
    }

    @Test
    void normalizesPinScopeCasingBeforePersisting() {
        stubTopic("PUBLISHED");
        when(topics.updateModerationFlags(TOPIC_ID, "GLOBAL", null, null)).thenReturn(true);

        service.moderateTopic(TOPIC_ID, new TopicModeration(" global ", null, null), OPERATOR_ID);

        verify(topics).updateModerationFlags(TOPIC_ID, "GLOBAL", null, null);
        verify(audit).append(eq("TOPIC"), eq(TOPIC_ID), eq(OPERATOR_ID), eq("MODERATE"), anyString());
    }

    // ---------- 回复 ----------

    @Test
    void adminCannotDeleteAnAcceptedAnswerEither() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(
                new ReplyRecord(11L, TOPIC_ID, AUTHOR_ID, null, null, 1, "<p>答</p>", 0, false, Instant.EPOCH, true)));
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(topic("PUBLISHED", 11L)));

        assertThrows(BusinessException.class, () -> service.deleteReply(11L, "违规", OPERATOR_ID));
        verify(replies, never()).softDeleteWithChildren(anyLong());
    }

    // ---------- 列表 ----------

    @Test
    void adminTopicListRejectsAnUnknownStatusFilter() {
        assertThrows(BusinessException.class, () -> service.listTopics("NOPE", null, null, 1, 20));
        verify(topics, never()).pageForAdmin(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void adminTopicListShortCircuitsCountAndAuthorLookupWhenApplicable() {
        // Empty first page: skips both countForAdmin and authors.findByIds
        when(topics.pageForAdmin("PUBLISHED", 3L, "kw", 0, 20)).thenReturn(List.of());
        var emptyFirst = service.listTopics("published", 3L, " kw ", 1, 20);
        assertEquals(0L, emptyFirst.totalElements());
        assertEquals(List.of(), emptyFirst.content());
        verify(topics, never()).countForAdmin(any(), any(), any());
        verify(authors, never()).findByIds(any());

        // Partial first page: skips countForAdmin but resolves authors
        when(topics.pageForAdmin("PUBLISHED", 3L, "partial", 0, 20)).thenReturn(List.of(topic("PUBLISHED", null)));
        var partialFirst = service.listTopics("PUBLISHED", 3L, "partial", 1, 20);
        assertEquals(1L, partialFirst.totalElements());
        assertEquals(1, partialFirst.content().size());
        verify(topics, never()).countForAdmin("PUBLISHED", 3L, "partial");
        verify(authors).findByIds(Set.of(AUTHOR_ID));

        // Full first page: calls countForAdmin
        when(topics.pageForAdmin("PUBLISHED", 3L, "full", 0, 1)).thenReturn(List.of(topic("PUBLISHED", null)));
        when(topics.countForAdmin("PUBLISHED", 3L, "full")).thenReturn(5L);
        var fullFirst = service.listTopics("PUBLISHED", 3L, "full", 1, 1);
        assertEquals(5L, fullFirst.totalElements());
        verify(topics).countForAdmin("PUBLISHED", 3L, "full");

        // Out-of-range page > 1: calls countForAdmin but skips authors.findByIds when rows are empty
        when(topics.pageForAdmin("PUBLISHED", 3L, "tail", 20, 20)).thenReturn(List.of());
        when(topics.countForAdmin("PUBLISHED", 3L, "tail")).thenReturn(3L);
        var emptySecond = service.listTopics("PUBLISHED", 3L, "tail", 2, 20);
        assertEquals(3L, emptySecond.totalElements());
        assertEquals(List.of(), emptySecond.content());
        verify(topics).countForAdmin("PUBLISHED", 3L, "tail");
        verify(authors, times(2)).findByIds(any());
    }

    @Test
    void adminReplyListShortCircuitsCountAndAuthorLookupWhenApplicable() {
        var row = new ForumReplyPersistencePort.AdminReplyRecord(
                302L, TOPIC_ID, "讨论", "art", "创作交流", AUTHOR_ID, null, 1, null, null,
                null, null, null, "<p>回复</p>", "PUBLISHED", 0L, 0L,
                false, false, Instant.EPOCH, null, null, null);

        // Empty first page: skips both countForAdmin and authors.findByIds
        when(replies.pageForAdmin("PUBLISHED", TOPIC_ID, null, "empty", 0, 20)).thenReturn(List.of());
        var emptyFirst = service.listReplies("PUBLISHED", TOPIC_ID, null, "empty", 1, 20);
        assertEquals(0L, emptyFirst.totalElements());
        assertEquals(List.of(), emptyFirst.content());
        verify(replies, never()).countForAdmin(any(), any(), any(), any());
        verify(authors, never()).findByIds(any());

        // Full first page: calls countForAdmin
        when(replies.pageForAdmin("PUBLISHED", TOPIC_ID, null, "full", 0, 1)).thenReturn(List.of(row));
        when(replies.countForAdmin("PUBLISHED", TOPIC_ID, null, "full")).thenReturn(4L);
        var fullFirst = service.listReplies("PUBLISHED", TOPIC_ID, null, "full", 1, 1);
        assertEquals(4L, fullFirst.totalElements());
        verify(replies).countForAdmin("PUBLISHED", TOPIC_ID, null, "full");
        verify(authors).findByIds(Set.of(AUTHOR_ID));

        // Out-of-range page > 1: calls countForAdmin but skips authors.findByIds when rows are empty
        when(replies.pageForAdmin("PUBLISHED", TOPIC_ID, null, "tail", 20, 20)).thenReturn(List.of());
        when(replies.countForAdmin("PUBLISHED", TOPIC_ID, null, "tail")).thenReturn(2L);
        var emptySecond = service.listReplies("PUBLISHED", TOPIC_ID, null, "tail", 2, 20);
        assertEquals(2L, emptySecond.totalElements());
        assertEquals(List.of(), emptySecond.content());
        verify(replies).countForAdmin("PUBLISHED", TOPIC_ID, null, "tail");
        verify(authors, times(1)).findByIds(any());
    }

    @Test
    void adminReplyListResolvesAuthorsParentContextImagesAndDeletionAuditInOneBatch() {
        var row = new ForumReplyPersistencePort.AdminReplyRecord(
                301L, TOPIC_ID, "冬季创作合志讨论", "art", "创作交流",
                AUTHOR_ID, 201L, null, 3, 77L, "<p>主楼原话内容</p>", "DELETED",
                88L, "<p>补充设定图 <img src=\"/api/v1/media/55/content\" /></p>", "DELETED",
                5L, 0L, false, false, Instant.EPOCH, OPERATOR_ID, Instant.EPOCH, "广告引流"
        );
        when(replies.pageForAdmin("DELETED", TOPIC_ID, null, "设定", 0, 20)).thenReturn(List.of(row));
        when(authors.findByIds(Set.of(AUTHOR_ID, 77L, 88L, OPERATOR_ID))).thenReturn(Map.of(
                AUTHOR_ID, new com.eypasoft.euframe.common.model.AuthorSummary(AUTHOR_ID, "云宝", "/av/1.png"),
                77L, new com.eypasoft.euframe.common.model.AuthorSummary(77L, "紫悦", ""),
                88L, new com.eypasoft.euframe.common.model.AuthorSummary(88L, "柔柔", ""),
                OPERATOR_ID, new com.eypasoft.euframe.common.model.AuthorSummary(OPERATOR_ID, "总编", "")
        ));

        var page = service.listReplies("deleted", TOPIC_ID, null, " 设定 ", 1, 20);
        assertEquals(1L, page.totalElements());
        assertEquals(1, page.content().size());
        verify(replies, never()).countForAdmin(any(), any(), any(), any());
        var item = page.content().getFirst();
        assertEquals("云宝", item.authorName());
        assertEquals("紫悦", item.parentAuthorName());
        assertEquals("主楼原话内容", item.parentExcerpt());
        assertEquals(true, item.parentDeleted());
        assertEquals("柔柔", item.replyToAuthorName());
        assertEquals("总编", item.deletedByName());
        assertEquals("广告引流", item.deleteReason());
        assertEquals(List.of("/api/v1/media/55/content"), item.imageUrls());

        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.listReplies("INVALID", null, null, null, 1, 20)).getStatus());
    }

    @Test
    void highlightReplyAuditsAndNotifiesAuthorOnlyWhenTurnedOn() {
        var reply = new ForumReplyPersistencePort.ReplyRecord(
                99L, TOPIC_ID, AUTHOR_ID, null, null, 2, "<p>精彩见解</p>", 3L, false, Instant.EPOCH, true);
        when(replies.findPublishedById(99L)).thenReturn(Optional.of(reply));
        stubTopic("PUBLISHED");
        when(replies.setHighlighted(anyLong(), anyBoolean())).thenReturn(true);

        service.highlightReply(99L, true, OPERATOR_ID);
        verify(audit).append("REPLY", 99L, OPERATOR_ID, "HIGHLIGHT", "topic=" + TOPIC_ID);
        verify(notifications).publish(any());

        service.highlightReply(99L, false, OPERATOR_ID);
        verify(audit).append("REPLY", 99L, OPERATOR_ID, "UNHIGHLIGHT", "topic=" + TOPIC_ID);
        verify(notifications, times(1)).publish(any());
    }

    // ---------- 版块门槛与分类 ----------

    @Test
    void boardAccessDefaultsAreFilledInAndBadValuesRejected() {
        when(boards.insertBoard(any())).thenReturn(Optional.of(5L));

        service.createBoard(new ManageForumUseCase.BoardUpsert(
                "water", "聊天灌水", "", "", 0, "ACTIVE", null, null, null), OPERATOR_ID);

        ArgumentCaptor<ForumBoardPersistencePort.BoardUpsert> captor =
                ArgumentCaptor.forClass(ForumBoardPersistencePort.BoardUpsert.class);
        verify(boards).insertBoard(captor.capture());
        // 缺省即"公开阅读 + 登录发帖"，与 V28 的列默认值一致
        assertEquals("PUBLIC", captor.getValue().viewAccess());
        assertEquals("SIGNIN", captor.getValue().postAccess());

        assertEquals(400, assertThrows(BusinessException.class, () -> service.createBoard(
                new ManageForumUseCase.BoardUpsert("water", "灌水", "", "", 0, "ACTIVE", null, "SECRET", null),
                OPERATOR_ID)).getStatus());
    }

    @Test
    void boardAccessIsNormalisedToUpperCase() {
        when(boards.insertBoard(any())).thenReturn(Optional.of(5L));

        service.createBoard(new ManageForumUseCase.BoardUpsert(
                "vip-lounge", "会员区", "", "", 0, "ACTIVE", 3L, "vip", "moderator"), OPERATOR_ID);

        ArgumentCaptor<ForumBoardPersistencePort.BoardUpsert> captor =
                ArgumentCaptor.forClass(ForumBoardPersistencePort.BoardUpsert.class);
        verify(boards).insertBoard(captor.capture());
        assertEquals("VIP", captor.getValue().viewAccess());
        assertEquals("MODERATOR", captor.getValue().postAccess());
        assertEquals(3L, captor.getValue().categoryId());
    }

    @Test
    void categorySlugAndNameAreValidatedBeforeInsert() {
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.createBoardCategory("A_B", "分类", 0, OPERATOR_ID)).getStatus());
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.createBoardCategory("valid-slug", "   ", 0, OPERATOR_ID)).getStatus());
        verify(boards, never()).insertCategory(anyString(), anyString(), anyInt());
    }

    @Test
    void categoryChangesAreAuditedAndMissingIdsAre404() {
        when(boards.insertCategory("pony-talk", "小马交流", 10)).thenReturn(Optional.of(8L));
        service.createBoardCategory("Pony-Talk", " 小马交流 ", 10, OPERATOR_ID);
        verify(audit).append("CATEGORY", 8L, OPERATOR_ID, "CREATE", "pony-talk 小马交流");

        when(boards.updateCategory(8L, "改名", 10)).thenReturn(false);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.updateBoardCategory(8L, "改名", 10, OPERATOR_ID)).getStatus());

        when(boards.deleteCategory(8L)).thenReturn(true);
        service.deleteBoardCategory(8L, OPERATOR_ID);
        verify(audit).append("CATEGORY", 8L, OPERATOR_ID, "DELETE", "");
    }

    // ---------- fixtures ----------

    private ForumNotification captureNotification() {
        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications).publish(captor.capture());
        return captor.getValue();
    }

    private void stubTopic(String status) {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(status, null)));
    }

    private static TopicRecord topic(String status, Long acceptedReplyId) {
        return new TopicRecord(TOPIC_ID, 3L, "chat", "聊天灌水", AUTHOR_ID, "DISCUSSION", acceptedReplyId,
                "标题", "<p>正文</p>", "", status, "PUBLIC", false, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, java.util.List.of(), true);
    }

}
