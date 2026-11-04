package com.eypasoft.euframe.interaction.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiBusinessCode;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.interaction.adapter.out.sanitization.JsoupCommentSanitizer;
import com.eypasoft.euframe.interaction.application.port.in.ArticleInteractionUseCase.CreateComment;
import com.eypasoft.euframe.interaction.application.port.out.ArticleInteractionAccessPort;
import com.eypasoft.euframe.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 全站评论开关的拒绝契约。
 *
 * <p>客户端要据此隐藏评论输入区，所以必须给专用业务码和 messageKey——
 * 前端不能靠匹配错误文案判断（换语言或改措辞即失效）。</p>
 */
class ArticleCommentPolicyTest {

    private static final long ARTICLE_ID = 45L;
    private static final long ACTOR = 7L;

    private InteractionPersistencePort persistence;
    private RuntimeSettingsProvider settings;
    private ArticleInteractionService service;

    @BeforeEach
    void setUp() {
        persistence = mock(InteractionPersistencePort.class);
        ArticleInteractionAccessPort access = mock(ArticleInteractionAccessPort.class);
        CommentAuthorDirectoryPort authors = mock(CommentAuthorDirectoryPort.class);
        CommentNotificationPort notifications = mock(CommentNotificationPort.class);
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        settings = mock(RuntimeSettingsProvider.class);

        when(access.canInteract(eq(ARTICLE_ID), any())).thenReturn(true);
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        service = new ArticleInteractionService(persistence, access, authors, notifications, userId -> { },
                new JsoupCommentSanitizer(), sanctions, settings);
    }

    @Test
    void rejectsCommentWithTheDedicatedCodeWhenCommentsAreDisabled() {
        when(settings.allowComments()).thenReturn(false);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> service.createComment(ARTICLE_ID, ACTOR, new CreateComment("hi", null, null, null)));

        assertEquals(ApiBusinessCode.COMMENTS_CLOSED, rejected.getCode());
        assertEquals("interaction.comments_closed", rejected.getMessageKey());
        // 关闭状态下不应产生任何写入
        verifyNoInteractions(persistence);
    }
}
