package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import org.springframework.stereotype.Component;

/** Resolves board membership and topic-body access for both rendering and interactions. */
@Component
class ForumTopicAccess {
    record Body(String requirement, boolean readable, boolean privileged, boolean moderator, boolean replied) { }

    private final ForumModeratorAuthority authority;
    private final ForumReplyPersistencePort replies;

    ForumTopicAccess(ForumModeratorAuthority authority, ForumReplyPersistencePort replies) {
        this.authority = authority;
        this.replies = replies;
    }

    boolean canModerate(TopicRecord topic, Viewer viewer) {
        return viewer.present() && authority.canModerateBoard(topic.boardId(), viewer.id(), viewer.moderator());
    }

    boolean canAccessBoard(TopicRecord topic, Viewer viewer) {
        return isAuthor(topic, viewer) || canAccessBoard(topic, viewer, canModerate(topic, viewer));
    }

    boolean canAccessBoard(TopicRecord topic, Viewer viewer, boolean moderator) {
        if (isAuthor(topic, viewer) || moderator) {
            return true;
        }
        return topic.boardActive() && allows(topic.boardViewAccess(), viewer, false);
    }

    void requireBoard(TopicRecord topic, Viewer viewer) {
        if (!canAccessBoard(topic, viewer)) {
            throw new BusinessException(404, "帖子不存在");
        }
    }

    Body body(TopicRecord topic, Viewer viewer) {
        return body(topic, viewer, canModerate(topic, viewer));
    }

    Body body(TopicRecord topic, Viewer viewer, boolean moderator) {
        boolean privileged = moderator || isAuthor(topic, viewer);
        boolean boardAllowed = privileged || (topic.boardActive() && allows(topic.boardViewAccess(), viewer, false));
        boolean needsReply = "REPLY".equals(topic.viewAccess())
                || (topic.contentHtml() != null && topic.contentHtml().contains("data-hide"));
        boolean replied = boardAllowed && !privileged && viewer.present() && needsReply
                && replies.hasUserReplied(topic.id(), viewer.id());
        boolean readable = boardAllowed && (privileged || allows(topic.viewAccess(), viewer, replied));
        String requirement = !boardAllowed || "PUBLIC".equals(topic.viewAccess())
                ? topic.boardViewAccess() : topic.viewAccess();
        return new Body(requirement, readable, privileged, moderator, replied);
    }

    private static boolean isAuthor(TopicRecord topic, Viewer viewer) {
        return viewer.present() && viewer.id() == topic.authorId();
    }

    private static boolean allows(String requirement, Viewer viewer, boolean replied) {
        return switch (requirement) {
            case "PUBLIC" -> true;
            case "SIGNIN" -> viewer.present();
            case "VIP" -> viewer.present() && viewer.vip();
            case "REPLY" -> replied;
            default -> false;
        };
    }
}
