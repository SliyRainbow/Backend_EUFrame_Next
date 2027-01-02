package com.eypasoft.euframe.engagement.interaction.application;

import org.mockito.Mockito;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase.CommentView;
import com.eypasoft.euframe.engagement.interaction.adapter.out.sanitization.JsoupCommentSanitizer;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase.CreateComment;
import com.eypasoft.euframe.engagement.interaction.application.port.out.ArticleInteractionAccessPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort.CommentNotification;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.ArticleSummary;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentRecord;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 评论 @ 提及：名单由客户端提交，因此必须当作不可信输入。
 * 覆盖去重、剔除自己、剔除不存在的用户、上限截断，以及提及通知的投递与幂等键。
 */
class ArticleCommentMentionTest {

    private static final long ARTICLE_ID = 45L;
    private static final long ACTOR = 7L;
    private static final long COMMENT_ID = 900L;

    private InteractionPersistencePort persistence;
    private ArticleInteractionAccessPort access;
    private CommentAuthorDirectoryPort authors;
    private CommentNotificationPort notifications;
    private ArticleInteractionService service;

    @BeforeEach
    void setUp() {
        persistence = mock(InteractionPersistencePort.class);
        access = mock(ArticleInteractionAccessPort.class);
        authors = mock(CommentAuthorDirectoryPort.class);
        notifications = mock(CommentNotificationPort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);

        when(access.canInteract(eq(ARTICLE_ID), any())).thenReturn(true);
        when(settings.allowComments()).thenReturn(true);
        when(persistence.findArticleSummary(ARTICLE_ID))
                .thenReturn(Optional.of(new ArticleSummary(ARTICLE_ID, "回归视频", "VIDEO")));

        // 未被禁言：SpeechGuard 拿到 empty 就直接放行
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        // sanitizer 用真实实现（纯函数）：断言的是业务规则，不是 mock 的复读
        service = new ArticleInteractionService(persistence, access, authors, notifications, userId -> { },
                new JsoupCommentSanitizer(), sanctions, settings, Mockito.mock(CommentViewerPolicy.class));
    }

    /** 落库时收到的提及名单。 */
    private List<Long> persistedMentions(List<Long> requested) {
        stubDirectory(1L, 2L, 3L, ACTOR);
        stubCreate(List.of());
        service.createComment(ARTICLE_ID, ACTOR, new CreateComment("hi", null, null, requested));
        ArgumentCaptor<List<Long>> captor = captureMentions();
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<List<Long>> captureMentions() {
        ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
        verify(persistence).createComment(anyLong(), anyLong(), isNull(), isNull(), any(), any(), captor.capture());
        return captor;
    }

    private void stubDirectory(Long... knownIds) {
        when(authors.findByIds(anySet())).thenAnswer(invocation -> {
            java.util.Set<Long> requested = invocation.getArgument(0);
            return requested.stream()
                    .filter(List.of(knownIds)::contains)
                    .collect(java.util.stream.Collectors.toMap(id -> id,
                            id -> new AuthorSummary(id, "用户" + id, null)));
        });
    }

    private void stubCreate(List<Long> storedMentions) {
        when(persistence.createComment(anyLong(), anyLong(), any(), any(), any(), any(), any()))
                .thenReturn(new CommentRecord(COMMENT_ID, ACTOR, null, "hi", "<p>hi</p>", Instant.now(),
                        0L, false, storedMentions, List.of(), true, null, null));
    }

    @Test
    void dropsSelfMentionsDuplicatesAndUnknownUsers() {
        // 3 存在；ACTOR 是自己；99 不存在；1 重复
        List<Long> stored = persistedMentions(List.of(1L, ACTOR, 99L, 1L, 3L));
        assertEquals(List.of(1L, 3L), stored);
    }

    @Test
    void capsMentionsAtTheColumnConstraint() {
        List<Long> many = IntStream.rangeClosed(100, 130).mapToObj(Long::valueOf).toList();
        stubDirectory(many.toArray(Long[]::new));
        stubCreate(List.of());
        service.createComment(ARTICLE_ID, ACTOR, new CreateComment("hi", null, null, many));
        // 与 ck_comment_mentions 的上限一致，超出会被数据库拒绝
        assertTrue(captureMentions().getValue().size() <= 10);
    }

    @Test
    @SuppressWarnings("unchecked")
    void notifiesEveryMentionedUserOnceWithAStableDedupeKey() {
        stubDirectory(1L, 3L, ACTOR);
        stubCreate(List.of(1L, 3L));
        service.createComment(ARTICLE_ID, ACTOR, new CreateComment("hi @用户1", null, null, List.of(1L, 3L)));

        ArgumentCaptor<List<CommentNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications, Mockito.times(1)).publishAll(captor.capture());

        List<CommentNotification> sent = captor.getValue();
        assertEquals(List.of(1L, 3L), sent.stream().map(CommentNotification::recipientId).toList());
        for (CommentNotification notification : sent) {
            assertEquals("ARTICLE_COMMENT_MENTION", notification.type());
            assertEquals(ACTOR, notification.actorId());
            assertEquals(ARTICLE_ID, notification.articleId());
            // 前端按 articleType 决定跳哪个详情路由，按 commentId 定位到那条评论
            assertEquals("VIDEO", notification.payload().get("articleType"));
            assertEquals(Long.toString(COMMENT_ID), notification.payload().get("commentId"));
            assertEquals("ARTICLE_COMMENT_MENTION:" + COMMENT_ID + ":" + notification.recipientId(),
                    notification.dedupeKey());
        }
    }

    @Test
    void sendsNothingWhenNobodyWasMentioned() {
        stubDirectory(1L);
        stubCreate(List.of());
        service.createComment(ARTICLE_ID, ACTOR, new CreateComment("hi", null, null, List.of()));
        verifyNoInteractions(notifications);
    }

    @Test
    void echoesMentionedDisplayNamesSoTheClientCanHighlightThem() {
        stubDirectory(1L, 3L, ACTOR);
        stubCreate(List.of(1L, 3L));
        CommentView view = service.createComment(
                ARTICLE_ID, ACTOR, new CreateComment("hi", null, null, List.of(1L, 3L)));

        assertEquals(List.of("1", "3"), view.mentions().stream().map(m -> m.userId()).toList());
        assertEquals(List.of("用户1", "用户3"), view.mentions().stream().map(m -> m.displayName()).toList());
    }

    @Test
    void skipsMentionsWhoseAccountDisappearedWhenRenderingTheView() {
        // 落库时存在、回显时已注销：名单里查不到就不回显，正文那段保持普通文字
        stubDirectory(ACTOR);
        stubCreate(List.of(1L));
        CommentView view = service.createComment(
                ARTICLE_ID, ACTOR, new CreateComment("hi", null, null, List.of()));
        assertEquals(List.of(), view.mentions());
    }
}
