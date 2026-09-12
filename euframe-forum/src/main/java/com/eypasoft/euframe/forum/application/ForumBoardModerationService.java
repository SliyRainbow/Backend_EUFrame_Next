package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.ForumModeratorAuthority.Action;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ManageForumUseCase;
import com.eypasoft.euframe.forum.application.port.in.ModerateBoardUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorApplicationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 版主的前台治理动作：先按目标所属版块判权，再复用管理端已有的处置实现
 * （{@link ManageForumUseCase}），避免同一套状态机与审计写两遍。
 */
@Service
public class ForumBoardModerationService implements ModerateBoardUseCase {

    private final ManageForumUseCase admin;
    private final ForumModeratorAuthority authority;
    private final ForumModeratorPersistencePort moderators;
    private final ForumBoardPersistencePort boards;
    private final ForumTopicPersistencePort topics;
    private final ForumReplyPersistencePort replies;
    private final ForumAuthorDirectoryPort people;
    private final ForumModerationAuditPort audit;
    private final ForumNotificationPort notifications;
    private final ForumTopicUseCase forumTopics;
    private final ForumModeratorApplicationPort applications;

    public ForumBoardModerationService(ManageForumUseCase admin,
                                       ForumModeratorAuthority authority,
                                       ForumModeratorPersistencePort moderators,
                                       ForumBoardPersistencePort boards,
                                       ForumTopicPersistencePort topics,
                                       ForumReplyPersistencePort replies,
                                       ForumAuthorDirectoryPort people,
                                       ForumModerationAuditPort audit,
                                       ForumNotificationPort notifications,
                                       ForumTopicUseCase forumTopics,
                                       ForumModeratorApplicationPort applications) {
        this.admin = admin;
        this.authority = authority;
        this.moderators = moderators;
        this.boards = boards;
        this.topics = topics;
        this.replies = replies;
        this.people = people;
        this.audit = audit;
        this.notifications = notifications;
        this.forumTopics = forumTopics;
        this.applications = applications;
    }

    @Override
    @Transactional(readOnly = true)
    public ModeratorScope myScope(long actorId, boolean siteWide) {
        if (siteWide) return new ModeratorScope(true, List.of());
        if (actorId <= 0) return new ModeratorScope(false, List.of());
        List<Long> boardIds = authority.moderatedBoards(actorId);
        if (boardIds.isEmpty()) return new ModeratorScope(false, List.of());
        Set<Long> wanted = new LinkedHashSet<>(boardIds);
        List<String> slugs = boards.listAll().stream()
                .filter(board -> wanted.contains(board.id()))
                .map(board -> board.slug())
                .toList();
        return new ModeratorScope(false, slugs);
    }

    @Override
    @Transactional(readOnly = true)
    public ForumTopicUseCase.TopicPage pendingQueue(long actorId, boolean siteWide, String cursor, int size) {
        List<Long> boardIds = siteWide ? List.of() : authority.moderatedBoards(actorId);
        return forumTopics.listForModeration("PENDING", boardIds, siteWide, cursor, size);
    }

    @Override
    public boolean applyForModerator(String boardSlug, long userId, String reason) {
        var board = boards.findActiveBySlug(normalizeSlug(boardSlug))
                .orElseThrow(() -> new BusinessException(404, "版块不存在"));
        if (moderators.isModerator(board.id(), userId)) {
            throw new BusinessException(400, "你已经是这个版块的版主了");
        }
        String note = reason == null ? "" : reason.trim();
        if (note.length() > 500) throw new BusinessException(400, "申请理由最长 500 字");
        // 重复提交静默返回 false：部分唯一索引已经保证同一人同一版块只有一份待处理申请
        return applications.submit(board.id(), userId, note).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ModeratorMember> listBoardModerators(String boardSlug) {
        var board = boards.findActiveBySlug(normalizeSlug(boardSlug))
                .orElseThrow(() -> new BusinessException(404, "版块不存在"));
        List<ForumModeratorPersistencePort.ModeratorRow> rows = moderators.listByBoard(board.id());
        if (rows.isEmpty()) return List.of();
        Map<Long, AuthorSummary> directory = people.findByIds(rows.stream()
                .map(ForumModeratorPersistencePort.ModeratorRow::userId)
                .collect(Collectors.toCollection(LinkedHashSet::new)));
        return rows.stream().map(row -> {
            AuthorSummary person = directory.get(row.userId());
            return new ModeratorMember(
                    Long.toString(row.userId()),
                    person == null ? "用户" + row.userId() : person.displayName(),
                    person == null || person.avatarUrl() == null ? "" : person.avatarUrl(),
                    row.grantedAt());
        }).toList();
    }

    // ---------- 帖子 ----------

    @Override
    public void reviewTopic(long topicId, boolean approve, String reason, long actorId, boolean siteWide) {
        guardTopic(topicId, actorId, siteWide, Action.REVIEW);
        admin.reviewTopic(topicId,
                approve ? ManageForumUseCase.ReviewDecision.APPROVE : ManageForumUseCase.ReviewDecision.REJECT,
                reason, actorId);
    }

    @Override
    public void pinTopicInBoard(long topicId, boolean pinned, long actorId, boolean siteWide) {
        var topic = guardTopic(topicId, actorId, siteWide, Action.PIN_BOARD);
        // 版主只能动版内置顶：已是全站置顶的帖子不让版主改，否则等于间接取消了全站置顶
        if (!siteWide && "GLOBAL".equals(topic.pinnedScope())) {
            throw new BusinessException(403, "该帖是全站置顶，只有管理员可以调整");
        }
        admin.moderateTopic(topicId,
                new ManageForumUseCase.TopicModeration(pinned ? "BOARD" : "NONE", null, null), actorId);
    }

    @Override
    public void featureTopic(long topicId, boolean featured, long actorId, boolean siteWide) {
        guardTopic(topicId, actorId, siteWide, Action.FEATURE);
        admin.moderateTopic(topicId,
                new ManageForumUseCase.TopicModeration(null, featured, null), actorId);
    }

    @Override
    public void lockTopic(long topicId, boolean locked, long actorId, boolean siteWide) {
        guardTopic(topicId, actorId, siteWide, Action.LOCK);
        admin.moderateTopic(topicId,
                new ManageForumUseCase.TopicModeration(null, null, locked), actorId);
    }

    @Override
    public void hideTopic(long topicId, String reason, long actorId, boolean siteWide) {
        guardTopic(topicId, actorId, siteWide, Action.HIDE);
        admin.hideTopic(topicId, reason, actorId);
    }

    @Override
    public void restoreTopic(long topicId, long actorId, boolean siteWide) {
        guardTopic(topicId, actorId, siteWide, Action.RESTORE);
        admin.restoreTopic(topicId, actorId);
    }

    @Override
    public void deleteTopic(long topicId, String reason, long actorId, boolean siteWide) {
        guardTopic(topicId, actorId, siteWide, Action.DELETE);
        admin.deleteTopic(topicId, reason, actorId);
    }

    @Override
    public void deleteReply(long replyId, String reason, long actorId, boolean siteWide) {
        var reply = replies.findPublishedById(replyId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        var topic = topics.findById(reply.topicId())
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        authority.requireBoardAuthority(topic.boardId(), actorId, siteWide, Action.DELETE_REPLY);
        admin.deleteReply(replyId, reason, actorId);
    }

    @Override
    @Transactional
    public void highlightReply(long replyId, boolean highlighted, long actorId, boolean siteWide) {
        var reply = replies.findPublishedById(replyId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        var topic = topics.findById(reply.topicId())
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        authority.requireBoardAuthority(topic.boardId(), actorId, siteWide, Action.HIGHLIGHT_REPLY);
        if (!replies.setHighlighted(replyId, highlighted)) return;

        audit.append("REPLY", replyId, actorId, highlighted ? "HIGHLIGHT" : "UNHIGHLIGHT", "topic=" + topic.id());
        // 只在"标为精彩"时提醒，取消不打扰；同一条回复反复标记也只提醒一次
        if (highlighted && reply.authorId() != actorId) {
            notifications.publish(new ForumNotification(
                    reply.authorId(), ForumNotificationPort.TYPE_REPLY_HIGHLIGHTED, actorId, topic.id(),
                    Map.of("topicTitle", topic.title()),
                    ForumNotificationPort.TYPE_REPLY_HIGHLIGHTED + ":" + replyId));
        }
    }

    @Override
    @Transactional
    public void moveTopic(long topicId, String targetBoardSlug, long actorId, boolean siteWide) {
        var topic = guardTopic(topicId, actorId, siteWide, Action.MOVE_BOARD);
        var target = boards.findActiveBySlug(normalizeSlug(targetBoardSlug))
                .orElseThrow(() -> new BusinessException(404, "目标版块不存在"));
        if (target.id() == topic.boardId()) throw new BusinessException(400, "帖子已经在这个版块了");
        // 目标版块也要有权限：否则版主可以把帖子塞进自己管不到的版块，等于绕过判权
        authority.requireBoardAuthority(target.id(), actorId, siteWide, Action.MOVE_BOARD);

        if (!topics.moveToBoard(topicId, target.id())) throw new BusinessException(400, "移动失败，请刷新后重试");
        audit.append("TOPIC", topicId, actorId, "MOVE_BOARD", topic.boardSlug() + " -> " + target.slug());
        if (topic.authorId() != actorId) {
            notifications.publish(new ForumNotification(
                    topic.authorId(), ForumNotificationPort.TYPE_TOPIC_MOVED, actorId, topicId,
                    Map.of("topicTitle", topic.title(), "boardName", target.name())));
        }
    }

    @Override
    public void acceptAnswer(long topicId, long replyId, long actorId, boolean siteWide) {
        guardTopic(topicId, actorId, siteWide, Action.ACCEPT_ANSWER);
        forumTopics.acceptReply(topicId, replyId, actorId, true);
        audit.append("TOPIC", topicId, actorId, "ACCEPT_ANSWER", "reply=" + replyId);
    }

    private ForumTopicPersistencePort.TopicRecord guardTopic(
            long topicId, long actorId, boolean siteWide, Action action) {
        var topic = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        authority.requireBoardAuthority(topic.boardId(), actorId, siteWide, action);
        return topic;
    }

    private static String normalizeSlug(String slug) {
        if (slug == null || slug.isBlank()) throw new BusinessException(400, "版块标识不能为空");
        return slug.trim().toLowerCase();
    }
}
