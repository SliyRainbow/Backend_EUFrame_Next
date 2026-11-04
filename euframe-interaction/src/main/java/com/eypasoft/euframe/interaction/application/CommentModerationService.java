package com.eypasoft.euframe.interaction.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.interaction.application.port.in.ModerateCommentsUseCase;
import com.eypasoft.euframe.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.interaction.application.port.out.CommentModerationPort;
import com.eypasoft.euframe.interaction.application.port.out.CommentModerationPort.CommentRow;
import com.eypasoft.euframe.interaction.application.port.out.CommentNotificationPort;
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
 * 后台评论管理。删除是软删除，作品的评论数由删除语句同事务递减；作品详情缓存里带着评论数，删完即作废。
 * 评论作者收到一条系统通知（不署审核员的名），老站游客的评论作者是占位账号，不发。
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class CommentModerationService implements ModerateCommentsUseCase {

    static final String COMMENT_DELETED_TYPE = "COMMENT_DELETED";
    static final int MAX_REASON_LENGTH = 500;
    private static final int MAX_KEYWORD_LENGTH = 100;
    private static final int NOTIFY_EXCERPT_LENGTH = 60;

    private final CommentModerationPort comments;
    private final CommentAuthorDirectoryPort authors;
    private final CommentNotificationPort notifications;

    public CommentModerationService(
            CommentModerationPort comments,
            CommentAuthorDirectoryPort authors,
            CommentNotificationPort notifications
    ) {
        this.comments = comments;
        this.authors = authors;
        this.notifications = notifications;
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
    @Transactional
    @CacheEvict(cacheNames = "content-article", key = "#result.articleId()")
    public Deletion delete(long commentId, String reason, long moderatorId) {
        if (moderatorId <= 0) throw new BusinessException(401, "请先登录");
        String normalizedReason = requireReason(reason);
        CommentRow comment = comments.findById(commentId)
                .orElseThrow(() -> new BusinessException(404, "评论不存在或所属作品已删除"));
        if (comment.status() == Status.DELETED) throw alreadyDeleted();
        CommentModerationPort.DeletedThread deleted = comments.deleteThread(commentId, moderatorId, normalizedReason);
        // 两位审核员同时删同一条：后提交的那个什么也没删到
        if (deleted.deleted() == 0) throw alreadyDeleted();
        if (comment.guestAuthorName() == null && comment.userId() != moderatorId) notifyAuthor(comment, normalizedReason);
        return new Deletion(comment.articleId(), deleted.deleted());
    }

    private void notifyAuthor(CommentRow comment, String reason) {
        Map<String, String> payload = new HashMap<>();
        // 与作品审核通知同一套键：消息页按 title 显示作品名、按 articleType 找作品页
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
                ? row.guestAuthorName() : author == null ? "用户" + row.userId() : author.displayName();
        return new Item(
                row.id(), row.articleId(), row.articleTitle(), row.articleType(), row.userId(), authorName,
                author == null ? "" : nullToEmpty(author.avatarUrl()), row.guestAuthorName() != null,
                row.parentId(), row.replyCount(), row.content(),
                row.status(), row.likeCount(), row.createdAt(), row.deletedBy(),
                row.deletedBy() == null ? null : deleter == null ? "用户" + row.deletedBy() : deleter.displayName(),
                row.deletedAt(), row.deleteReason()
        );
    }

    private static Set<Long> peopleOf(List<CommentRow> rows) {
        Set<Long> ids = new LinkedHashSet<>();
        for (CommentRow row : rows) {
            ids.add(row.userId());
            if (row.deletedBy() != null) ids.add(row.deletedBy());
        }
        return ids;
    }

    /** 作者会在通知里看到它，必须写；过长的截断而不是报错 */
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
