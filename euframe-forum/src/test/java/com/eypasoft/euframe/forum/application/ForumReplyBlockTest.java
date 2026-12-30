package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.CreateReply;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplySort;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForumReplyBlockTest {
    private static final long TOPIC_ID = 42L;
    private static final long TOPIC_AUTHOR = 7L;
    private static final long FLOOR_AUTHOR = 8L;
    private static final long REPLY_TARGET = 9L;
    private static final long BLOCKED_ACTOR = 21L;
    private static final long VIEWER = 50L;
    private static final long STAFF = 99L;

    private ForumTopicPersistencePort topics;
    private ForumReplyPersistencePort replies;
    private UserBlockDirectory userBlocks;
    private ForumReplyService service;

    @BeforeEach
    void setUp() {
        topics = mock(ForumTopicPersistencePort.class);
        replies = mock(ForumReplyPersistencePort.class);
        ForumAuthorDirectoryPort authors = mock(ForumAuthorDirectoryPort.class);
        ForumGrowthPort growth = mock(ForumGrowthPort.class);
        ForumNotificationPort notifications = mock(ForumNotificationPort.class);
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        ForumDiscussionAccess access = mock(ForumDiscussionAccess.class);
        userBlocks = mock(UserBlockDirectory.class);

        when(authors.findByIds(any())).thenReturn(Map.of());
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        when(access.requireReadable(any(), any())).thenReturn(new ForumDiscussionAccess.Reader(false));

        TopicRecord topic = new TopicRecord(
                TOPIC_ID, 1L, "tech", "Tech", TOPIC_AUTHOR, "DISCUSSION", null,
                "Topic Title", "<p>Body</p>", "", "PUBLISHED", "PUBLIC", false, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, List.of(), true
        );
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic));
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(topic));

        service = new ForumReplyService(
                topics, replies, authors, new JsoupForumContentSanitizer(), growth, notifications,
                new ForumMentionNotifier(authors, notifications), sanctions, access,
                RuntimeSettingsProvider.DEFAULTS, userBlocks
        );
    }

    @Test
    void rejectsFloorReplyWith403WhenTopicAuthorBlockedActor() {
        when(userBlocks.isBlocked(TOPIC_AUTHOR, BLOCKED_ACTOR)).thenReturn(true);

        assertThatThrownBy(() -> service.createReply(TOPIC_ID, BLOCKED_ACTOR, new CreateReply("<p>hi</p>", null, null)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(403);
                    assertThat(ex.getMessageKey()).isEqualTo("forum.blocked_by_author");
                });
        verify(replies, never()).insertFloor(anyLong(), anyLong(), any());
    }

    @Test
    void rejectsChildReplyWith403WhenParentFloorAuthorBlockedActor() {
        when(userBlocks.isBlocked(TOPIC_AUTHOR, BLOCKED_ACTOR)).thenReturn(false);
        when(userBlocks.isBlocked(FLOOR_AUTHOR, BLOCKED_ACTOR)).thenReturn(true);
        when(replies.findPublishedById(10L)).thenReturn(Optional.of(
                new ReplyRecord(10L, TOPIC_ID, FLOOR_AUTHOR, null, null, 1, "<p>floor</p>", 0, false, Instant.EPOCH, true)));

        assertThatThrownBy(() -> service.createReply(TOPIC_ID, BLOCKED_ACTOR, new CreateReply("<p>reply</p>", 10L, null)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(403));
        verify(replies, never()).insertChild(anyLong(), anyLong(), anyLong(), any(), any());
    }

    @Test
    void rejectsChildReplyWith403WhenExplicitReplyToUserBlockedActor() {
        when(userBlocks.isBlocked(TOPIC_AUTHOR, BLOCKED_ACTOR)).thenReturn(false);
        when(userBlocks.isBlocked(FLOOR_AUTHOR, BLOCKED_ACTOR)).thenReturn(false);
        when(userBlocks.isBlocked(REPLY_TARGET, BLOCKED_ACTOR)).thenReturn(true);
        when(replies.findPublishedById(10L)).thenReturn(Optional.of(
                new ReplyRecord(10L, TOPIC_ID, FLOOR_AUTHOR, null, null, 1, "<p>floor</p>", 0, false, Instant.EPOCH, true)));

        assertThatThrownBy(() -> service.createReply(TOPIC_ID, BLOCKED_ACTOR, new CreateReply("<p>reply</p>", 10L, REPLY_TARGET)))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(403));
        verify(replies, never()).insertChild(anyLong(), anyLong(), anyLong(), any(), any());
    }

    @Test
    void allowsExemptStaffToReplyEvenWhenBlockExists() {
        when(userBlocks.isBlocked(TOPIC_AUTHOR, STAFF)).thenReturn(false);
        ReplyRecord created = new ReplyRecord(100L, TOPIC_ID, STAFF, null, null, 2, "<p>mod</p>", 0, false, Instant.EPOCH, true);
        when(replies.insertFloor(eq(TOPIC_ID), eq(STAFF), any())).thenReturn(Optional.of(created));

        var view = service.createReply(TOPIC_ID, STAFF, new CreateReply("<p>mod</p>", null, null));
        assertThat(view.id()).isEqualTo("100");
    }

    @Test
    void passesBlockedAuthorsToPersistenceForRegularViewerAndSkipsFilterForStaffViewer() {
        Set<Long> blocked = Set.of(BLOCKED_ACTOR);
        when(userBlocks.blockedUserIdsForViewer(VIEWER)).thenReturn(blocked);
        when(replies.listFloors(TOPIC_ID, null, 21, ReplySort.OLDEST, null, blocked)).thenReturn(List.of());
        when(replies.listHighlighted(TOPIC_ID, 3, blocked)).thenReturn(List.of());
        when(replies.countChildren(List.of(), blocked)).thenReturn(Map.of());

        service.listReplies(TOPIC_ID, null, 20, ReplySort.OLDEST, false, VIEWER);
        verify(replies).listFloors(TOPIC_ID, null, 21, ReplySort.OLDEST, null, blocked);
        verify(replies).listHighlighted(TOPIC_ID, 3, blocked);

        when(userBlocks.blockedUserIdsForViewer(STAFF)).thenReturn(Set.of());
        when(replies.listFloors(TOPIC_ID, null, 21, ReplySort.OLDEST, null)).thenReturn(List.of());
        when(replies.listHighlighted(TOPIC_ID, 3)).thenReturn(List.of());
        when(replies.countChildren(List.of())).thenReturn(Map.of());

        service.listReplies(TOPIC_ID, null, 20, ReplySort.OLDEST, false, STAFF);
        verify(replies).listFloors(TOPIC_ID, null, 21, ReplySort.OLDEST, null);
        verify(replies, never()).listFloors(eq(TOPIC_ID), isNull(), anyInt(), eq(ReplySort.OLDEST), isNull(), eq(Set.of()));
    }

    @Test
    void hidesBlockedFloorWhenExpandingChildrenForRegularViewer() {
        when(userBlocks.blockedUserIdsForViewer(VIEWER)).thenReturn(Set.of(BLOCKED_ACTOR));
        when(replies.findPublishedById(10L)).thenReturn(Optional.of(
                new ReplyRecord(10L, TOPIC_ID, BLOCKED_ACTOR, null, null, 1, "<p>floor</p>", 0, false, Instant.EPOCH, true)));

        assertThatThrownBy(() -> service.listChildren(TOPIC_ID, 10L, null, 20, VIEWER))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(404));
    }
}
