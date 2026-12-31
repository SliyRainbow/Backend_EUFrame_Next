package com.eypasoft.euframe.engagement.interaction.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentModerationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentModerationPort.ApprovedComment;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentModerationPort.CommentRow;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.EngagementChangePort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 后台评论审核与治理服务。
 *
 * <p>支持查询各状态评论、通过待审核评论及软删除违规评论，同事务维护所属作品公开评论计数与缓存失效。</p>
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class CommentModerationService implements ModerateCommentsUseCase {

    static final String COMMENT_DELETED_TYPE = "COMMENT_DELETED";
    private static final String COMMENT_TYPE = "ARTICLE_COMMENT";
    private static final String COMMENT_REPLY_TYPE = "ARTICLE_COMMENT_REPLY";
    private static final String COMMENT_MENTION_TYPE = "ARTICLE_COMMENT_MENTION";
    static final int MAX_REASON_LENGTH = 500;
    private static final int MAX_KEYWORD_LENGTH = 100;
    private static final int NOTIFY_EXCERPT_LENGTH = 60;

    private final CommentModerationPort comments;
    private final CommentAuthorDirectoryPort authors;
    private final CommentNotificationPort notifications;
    private final EngagementChangePort engagementChanges;

    public CommentModerationService(
            CommentModerationPort comments,
            CommentAuthorDirectoryPort authors,
            CommentNotificationPort notifications
    ) {
        this(comments, authors, notifications, actorId -> { });
    }

    @Autowired
    public CommentModerationService(
            CommentModerationPort comments,
            CommentAuthorDirectoryPort authors,
            CommentNotificationPort notifications,
            EngagementChangePort engagementChanges
    ) {
        this.comments = comments;
        this.authors = authors;
        this.notifications = notifications;
        this.engagementChanges = engagementChanges == null ? actorId -> { } : engagementChanges;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<Item> list(Query query, PageWindow page) {
        Query normalized = new Query(normalizeKeyword(query.keyword()), positiveOrNull(query.articleId()),
                positiveOrNull(query.userId()), query.status());
        List<CommentRow> rows = comments.find(normalized, page.offset(), page.size());
        long total = comments.count(normalized);
        Map<Long, AuthorSummary> people = authors.findByIds(peopleOf(rows));
        return PageResult.of(rows.stream().map(row -> item(row, people)).toList(), page, total);
    }

    @Override
    @Transactional(readOnly = true)
    public long count(Query query) {
        Query effective = query == null ? new Query(null, null, null, null) : query;
        Query normalized = new Query(normalizeKeyword(effective.keyword()), positiveOrNull(effective.articleId()),
                positiveOrNull(effective.userId()), effective.status());
        return comments.count(normalized);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = "content-article", key = "#result.articleId()")
    public Approval approve(long commentId, long moderatorId) {
        if (moderatorId <= 0) throw new BusinessException(401, "请先登录");
        ApprovedComment approved = comments.approvePending(commentId);
        engagementChanges.engagementChanged(approved.userId());
        boolean hasMentions = !approved.mentionUserIds().isEmpty();
        boolean hasParticipants = (approved.articleAuthorId() > 0 && approved.articleAuthorId() != approved.userId())
                || (approved.parentUserId() != null && approved.parentUserId() > 0)
                || (approved.replyToUserId() != null && approved.replyToUserId() > 0);
        if (hasMentions || hasParticipants) {
            Set<Long> lookupIds = new LinkedHashSet<>(approved.mentionUserIds());
            lookupIds.add(approved.userId());
            Map<Long, AuthorSummary> directory = authors.findByIds(lookupIds);
            String actorName = displayNameOf(approved.userId(), directory.get(approved.userId()));
            Map<String, String> payload = Map.of(
                    "articleTitle", nullToEmpty(approved.articleTitle()),
                    "articleType", nullToEmpty(approved.articleType()),
                    "commentId", Long.toString(approved.id()),
                    "excerpt", excerpt(approved.content()),
                    "actorName", actorName
            );
            Set<Long> notified = new LinkedHashSet<>();
            notified.add(approved.userId());
            for (Long recipient : approved.mentionUserIds()) {
                if (recipient == null || recipient <= 0 || !directory.containsKey(recipient)
                        || !notified.add(recipient)) {
                    continue;
                }
                notifications.publish(new CommentNotificationPort.CommentNotification(
                        recipient, COMMENT_MENTION_TYPE, approved.userId(), approved.articleId(), payload,
                        COMMENT_MENTION_TYPE + ":" + approved.id() + ":" + recipient
                ));
            }
            if (approved.replyToUserId() != null && approved.replyToUserId() > 0
                    && !approved.replyTargetIsLegacyGuest() && notified.add(approved.replyToUserId())) {
                notifications.publish(new CommentNotificationPort.CommentNotification(
                        approved.replyToUserId(), COMMENT_REPLY_TYPE, approved.userId(), approved.articleId(), payload,
                        COMMENT_REPLY_TYPE + ":" + approved.id() + ":" + approved.replyToUserId()
                ));
            }
            if (approved.parentUserId() != null && approved.parentUserId() > 0 && notified.add(approved.parentUserId())) {
                notifications.publish(new CommentNotificationPort.CommentNotification(
                        approved.parentUserId(), COMMENT_REPLY_TYPE, approved.userId(), approved.articleId(), payload,
                        COMMENT_REPLY_TYPE + ":" + approved.id() + ":" + approved.parentUserId()
                ));
            }
            if (approved.articleAuthorId() > 0 && notified.add(approved.articleAuthorId())) {
                notifications.publish(new CommentNotificationPort.CommentNotification(
                        approved.articleAuthorId(), COMMENT_TYPE, approved.userId(), approved.articleId(), payload,
                        COMMENT_TYPE + ":" + approved.id() + ":" + approved.articleAuthorId()
                ));
            }
        }
        return new Approval(approved.articleId(), approved.id());
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = "content-article", key = "#result.articleId()")
    public Deletion delete(long commentId, String reason, long moderatorId) {
        if (moderatorId <= 0) throw new BusinessException(401, "请先登录");
        String normalizedReason = requireReason(reason);
        CommentRow comment = comments.findById(commentId)
                .orElseThrow(() -> new BusinessException(404, "评论不存在或所属作品已删除"));
        if (comment.status() == Status.DELETED) throw alreadyDeleted();
        CommentModerationPort.DeletedThread deleted = comments.deleteThread(commentId, moderatorId, normalizedReason);
        if (deleted.deleted() == 0) throw alreadyDeleted();
        if (comment.guestAuthorName() == null && comment.userId() != moderatorId) notifyAuthor(comment, normalizedReason);
        return new Deletion(comment.articleId(), deleted.deleted());
    }

    private void notifyAuthor(CommentRow comment, String reason) {
        Map<String, String> payload = new HashMap<>();
        payload.put("title", nullToEmpty(comment.articleTitle()));
        payload.put("articleType", nullToEmpty(comment.articleType()));
        payload.put("commentId", Long.toString(comment.id()));
        payload.put("excerpt", excerpt(comment.content()));
        payload.put("reason", reason);
        notifications.publish(new CommentNotificationPort.CommentNotification(
                comment.userId(), COMMENT_DELETED_TYPE, null, comment.articleId(), payload,
                COMMENT_DELETED_TYPE + ":" + comment.id()
        ));
    }

    private static Item item(CommentRow row, Map<Long, AuthorSummary> people) {
        AuthorSummary author = people.get(row.userId());
        AuthorSummary deleter = row.deletedBy() == null ? null : people.get(row.deletedBy());
        String authorName = row.guestAuthorName() != null
                ? row.guestAuthorName() : displayNameOf(row.userId(), author);
        return new Item(
                row.id(), row.articleId(), row.articleTitle(), row.articleType(), row.userId(), authorName,
                author == null ? "" : nullToEmpty(author.avatarUrl()), row.guestAuthorName() != null,
                row.parentId(), replyContextOf(row, people), row.replyCount(), row.content(),
                row.status(), row.likeCount(), row.createdAt(), row.deletedBy(),
                row.deletedBy() == null ? null : displayNameOf(row.deletedBy(), deleter),
                row.deletedAt(), row.deleteReason()
        );
    }

    private static ReplyContext replyContextOf(CommentRow row, Map<Long, AuthorSummary> people) {
        if (row.parentId() == null) return null;
        CommentModerationPort.ReplyTarget target = row.replyTarget();
        if (target == null) {
            return new ReplyContext(row.parentId(), "", "", false, null);
        }
        String parentAuthorName = target.parentGuestAuthorName() != null
                ? target.parentGuestAuthorName()
                : target.parentUserId() == null ? "" : displayNameOf(target.parentUserId(), people.get(target.parentUserId()));
        String replyToAuthorName = resolveReplyTargetName(target, parentAuthorName, people);
        boolean parentDeleted = target.parentStatus() == null || target.parentStatus() == Status.DELETED;
        String parentExcerpt = collapseWhitespace(nullToEmpty(target.parentExcerpt()));
        return new ReplyContext(row.parentId(), parentAuthorName, parentExcerpt, parentDeleted, replyToAuthorName);
    }

    private static String resolveReplyTargetName(
            CommentModerationPort.ReplyTarget target,
            String parentAuthorName,
            Map<Long, AuthorSummary> people
    ) {
        if (target.guestReplyToName() != null) {
            return target.guestReplyToName().equals(parentAuthorName) ? null : target.guestReplyToName();
        }
        if (target.replyToUserId() == null || target.replyToUserId().equals(target.parentUserId())) {
            return null;
        }
        String candidate = displayNameOf(target.replyToUserId(), people.get(target.replyToUserId()));
        return candidate.equals(parentAuthorName) ? null : candidate;
    }

    private static String displayNameOf(long userId, AuthorSummary summary) {
        return summary == null ? "用户" + userId : summary.displayName();
    }

    private static String collapseWhitespace(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    private static Set<Long> peopleOf(List<CommentRow> rows) {
        Set<Long> ids = new LinkedHashSet<>();
        for (CommentRow row : rows) {
            ids.add(row.userId());
            if (row.deletedBy() != null) ids.add(row.deletedBy());
            CommentModerationPort.ReplyTarget target = row.replyTarget();
            if (target != null) {
                if (target.parentUserId() != null) ids.add(target.parentUserId());
                if (target.replyToUserId() != null) ids.add(target.replyToUserId());
            }
        }
        return ids;
    }

    private static String requireReason(String reason) {
        String normalized = reason == null ? "" : reason.trim();
        if (normalized.isEmpty()) throw new BusinessException("请填写删除原因，评论作者会在通知里看到它");
        return normalized.length() <= MAX_REASON_LENGTH ? normalized : normalized.substring(0, MAX_REASON_LENGTH);
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) return null;
        String normalized = keyword.trim();
        return normalized.length() <= MAX_KEYWORD_LENGTH ? normalized : normalized.substring(0, MAX_KEYWORD_LENGTH);
    }

    private static Long positiveOrNull(Long value) {
        return value == null || value <= 0 ? null : value;
    }

    private static String excerpt(String content) {
        String text = nullToEmpty(content);
        return text.length() <= NOTIFY_EXCERPT_LENGTH ? text : text.substring(0, NOTIFY_EXCERPT_LENGTH) + "…";
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static BusinessException alreadyDeleted() {
        return new BusinessException(409, "这条评论已经删除了，请刷新后查看");
    }
}
