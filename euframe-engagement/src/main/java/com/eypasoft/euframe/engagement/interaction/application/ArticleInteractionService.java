package com.eypasoft.euframe.engagement.interaction.application;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;

import com.eypasoft.euframe.common.model.AuthorSummary;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase;
import com.eypasoft.euframe.engagement.interaction.application.port.out.ArticleInteractionAccessPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentArticleSnapshotPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentContentSanitizerPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.EngagementChangePort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.in.SpeechGuard;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.cache.annotation.CacheEvict;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheConfig;

@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class ArticleInteractionService implements ArticleInteractionUseCase {
    private static final Pattern FORBIDDEN_CONTROLS = Pattern.compile(
            "[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F-\\x9F\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]"
    );
    /** 与论坛 ForumMentionParser.MAX_MENTIONS 对齐；同时是 ck_comment_mentions 的上限。 */
    private static final int MAX_MENTIONS = 10;
    private static final int NOTIFY_EXCERPT_LENGTH = 60;
    private static final String COMMENT_TYPE = "ARTICLE_COMMENT";
    private static final String COMMENT_REPLY_TYPE = "ARTICLE_COMMENT_REPLY";
    private static final String COMMENT_MENTION_TYPE = "ARTICLE_COMMENT_MENTION";
    private static final String ARTICLE_LIKE_TYPE = "ARTICLE_LIKE";
    private static final String COMMENT_LIKE_TYPE = "ARTICLE_COMMENT_LIKE";

    private final InteractionPersistencePort persistence;
    private final ArticleInteractionAccessPort access;
    private final CommentAuthorDirectoryPort authors;
    private final CommentNotificationPort notifications;
    private final EngagementChangePort engagementChanges;
    private final CommentContentSanitizerPort sanitizer;
    private final UserSanctionQuery sanctions;
    private final RuntimeSettingsProvider settings;
    private final CommentViewerPolicy viewers;
    private final CommentArticleSnapshotPort articleSnapshots;
    private final UserBlockDirectory userBlocks;

    public ArticleInteractionService(
            InteractionPersistencePort persistence,
            ArticleInteractionAccessPort access,
            CommentAuthorDirectoryPort authors,
            CommentNotificationPort notifications,
            EngagementChangePort engagementChanges,
            CommentContentSanitizerPort sanitizer,
            UserSanctionQuery sanctions,
            RuntimeSettingsProvider settings,
            CommentViewerPolicy viewers
    ) {
        this(persistence, access, authors, notifications, engagementChanges, sanitizer, sanctions, settings,
                viewers, Optional.empty(), UserBlockDirectory.NONE);
    }

    public ArticleInteractionService(
            InteractionPersistencePort persistence,
            ArticleInteractionAccessPort access,
            CommentAuthorDirectoryPort authors,
            CommentNotificationPort notifications,
            EngagementChangePort engagementChanges,
            CommentContentSanitizerPort sanitizer,
            UserSanctionQuery sanctions,
            RuntimeSettingsProvider settings,
            CommentViewerPolicy viewers,
            Optional<CommentArticleSnapshotPort> articleSnapshots
    ) {
        this(persistence, access, authors, notifications, engagementChanges, sanitizer, sanctions, settings,
                viewers, articleSnapshots, UserBlockDirectory.NONE);
    }

    @Autowired
    public ArticleInteractionService(
            InteractionPersistencePort persistence,
            ArticleInteractionAccessPort access,
            CommentAuthorDirectoryPort authors,
            CommentNotificationPort notifications,
            EngagementChangePort engagementChanges,
            CommentContentSanitizerPort sanitizer,
            UserSanctionQuery sanctions,
            RuntimeSettingsProvider settings,
            CommentViewerPolicy viewers,
            Optional<CommentArticleSnapshotPort> articleSnapshots,
            UserBlockDirectory userBlocks
    ) {
        this.persistence = persistence;
        this.access = access;
        this.authors = authors;
        this.notifications = notifications;
        this.engagementChanges = engagementChanges;
        this.sanitizer = sanitizer;
        this.sanctions = sanctions;
        this.settings = settings;
        this.viewers = viewers;
        this.articleSnapshots = articleSnapshots == null
                ? CommentArticleSnapshotPort.NONE
                : articleSnapshots.orElse(CommentArticleSnapshotPort.NONE);
        this.userBlocks = userBlocks == null ? UserBlockDirectory.NONE : userBlocks;
    }

    @Override
    @Transactional(readOnly = true)
    public ArticleStatus getArticleStatus(long articleId, Long actorId) {
        requireAccessible(articleId, actorId);
        return new ArticleStatus(actorId != null && actorId > 0 && persistence.isArticleLiked(articleId, actorId));
    }

    @Override
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    public boolean addArticleLike(long articleId, long actorId) {
        requireActor(actorId);
        requireAccessible(articleId, actorId);
        if (persistence.addArticleLike(articleId, actorId)) {
            engagementChanges.engagementChanged(actorId);
            notifyArticleLiked(articleId, actorId);
        }
        return true;
    }

    @Override
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    public boolean removeArticleLike(long articleId, long actorId) {
        requireActor(actorId);
        requireAccessible(articleId, actorId);
        if (persistence.removeArticleLike(articleId, actorId)) engagementChanges.engagementChanged(actorId);
        return false;
    }

    @Override
    @Transactional(readOnly = true)
    public CommentPage getComments(long articleId, Long actorId, Long cursor, int size, CommentSort sort) {
        requireAccessible(articleId, actorId);
        int safeSize = Math.max(1, Math.min(size, 50));
        if (cursor != null && cursor <= 0) throw new BusinessException("评论游标无效");
        long queryActorId = actorId == null || actorId <= 0 ? -1 : actorId;
        Set<Long> excludedAuthorIds = userBlocks.blockedUserIdsForViewer(actorId);
        InteractionPersistencePort.CommentSlice slice = excludedAuthorIds.isEmpty()
                ? persistence.findComments(articleId, queryActorId, cursor, safeSize, sort == CommentSort.HOT)
                : persistence.findComments(articleId, queryActorId, cursor, safeSize, sort == CommentSort.HOT, excludedAuthorIds);
        Map<Long, AuthorSummary> directory = authors.findByIds(collectUserIds(slice));
        return new CommentPage(
                slice.roots().stream().map(comment -> view(comment, directory)).toList(),
                slice.nextCursor() == null ? null : Long.toString(slice.nextCursor()),
                slice.hasMore()
        );
    }

    @Override
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    @Transactional
    public CommentView createComment(long articleId, long actorId, CreateComment command) {
        requireActor(actorId);
        requireAccessible(articleId, actorId);
        // 专用业务码：客户端据此隐藏评论输入区，不能靠匹配文案判断（换语言即失效）
        if (!settings.allowComments()) {
            throw new BusinessException(FailureReason.COMMENTS_CLOSED, "interaction.comments_closed", "评论功能已关闭");
        }
        SpeechGuard.requireCanSpeak(sanctions, actorId);
        if (command == null) throw new BusinessException("评论参数不能为空");
        // 正文按富文本收：净化后入库，再派生纯文本投影给通知/列表用
        String contentHtml = sanitizer.sanitize(stripControls(command.content()));
        String contentText = normalizeComment(sanitizer.toText(contentHtml));
        com.eypasoft.euframe.common.utils.SensitiveWordMatcher.of(settings).requireClean(contentText, "评论内容");
        InteractionPersistencePort.ArticleSummary article = persistence.findArticleSummary(articleId).orElse(null);
        if (article != null && article.authorId() > 0 && article.authorId() != actorId
                && userBlocks.isBlocked(article.authorId(), actorId)) {
            throw new BusinessException(403, "interaction.blocked_by_author", "对方已将你拉黑，无法评论");
        }

        Long rootId = null;
        Long replyToUserId = command.replyToUserId();
        String guestReplyToName = null;
        InteractionPersistencePort.CommentTarget parentTarget = null;
        if (command.parentId() != null) {
            if (command.parentId() <= 0) throw new BusinessException("父评论无效");
            InteractionPersistencePort.CommentTarget parent = persistence
                    .findVisibleComment(articleId, command.parentId())
                    .orElseThrow(() -> new BusinessException(404, "父评论不存在"));
            parentTarget = parent;
            rootId = parent.parentId() == null ? parent.id() : parent.parentId();
            if (replyToUserId == null) replyToUserId = parent.userId();
            if (replyToUserId <= 0 || !persistence.isUserInThread(articleId, rootId, replyToUserId)) {
                throw new BusinessException("回复目标不属于当前评论线程");
            }
            boolean parentIsGuest = parent.guestAuthorName() != null && !parent.guestAuthorName().isBlank();
            if (replyToUserId == parent.userId() && parentIsGuest) {
                guestReplyToName = parent.guestAuthorName();
            }
            if (!parentIsGuest && parent.userId() > 0 && parent.userId() != actorId
                    && userBlocks.isBlocked(parent.userId(), actorId)) {
                throw new BusinessException(403, "interaction.blocked_by_author", "对方已将你拉黑，无法回复");
            }
            if (replyToUserId > 0 && replyToUserId != actorId && guestReplyToName == null
                    && (parentIsGuest || replyToUserId != parent.userId())
                    && userBlocks.isBlocked(replyToUserId, actorId)) {
                throw new BusinessException(403, "interaction.blocked_by_author", "对方已将你拉黑，无法回复");
            }
        } else if (replyToUserId != null) {
            throw new BusinessException("根评论不能指定回复用户");
        }

        boolean pending = settings.commentRequireReview() && !command.bypassReview();
        List<Long> mentions = resolveMentions(command.mentionUserIds(), actorId);
        InteractionPersistencePort.CommentRecord created;
        if (guestReplyToName != null) {
            created = persistence.createComment(
                    articleId, actorId, rootId, replyToUserId, contentText, contentHtml, mentions, pending, guestReplyToName
            );
        } else {
            created = pending
                    ? persistence.createComment(
                            articleId, actorId, rootId, replyToUserId, contentText, contentHtml, mentions, true
                    )
                    : persistence.createComment(
                            articleId, actorId, rootId, replyToUserId, contentText, contentHtml, mentions
                    );
        }
        Map<Long, AuthorSummary> directory = authors.findByIds(collectUserIds(created));
        if (!pending) {
            engagementChanges.engagementChanged(actorId);
            notifyCommentParticipants(articleId, actorId, parentTarget, replyToUserId, guestReplyToName != null, created, directory);
        }
        return view(created, directory, pending);
    }

    @Override
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    @Transactional
    public int deleteOwnComment(long articleId, long commentId, long actorId) {
        requireActor(actorId);
        if (articleId <= 0 || commentId <= 0) {
            throw new BusinessException(400, "评论参数无效");
        }
        int deleted = persistence.deleteOwnComment(articleId, commentId, actorId);
        if (deleted > 0) {
            engagementChanges.engagementChanged(actorId);
        }
        return deleted;
    }

    @Override
    @Transactional
    public CommentView editOwnComment(long articleId, long commentId, long actorId, String content) {
        requireActor(actorId);
        requireAccessible(articleId, actorId);
        if (commentId <= 0) {
            throw new BusinessException(400, "评论参数无效");
        }
        SpeechGuard.requireCanSpeak(sanctions, actorId);
        InteractionPersistencePort.CommentState target = persistence.findCommentState(articleId, commentId)
                .orElseThrow(() -> new BusinessException(404, "评论不存在"));
        if ("DELETED".equals(target.status()) || "HIDDEN".equals(target.status())) {
            throw new BusinessException(404, "评论不存在");
        }
        if (target.guestAuthorName() != null || target.userId() != actorId) {
            throw new BusinessException(403, "只能编辑自己的评论");
        }
        if (!target.authorInGoodStanding()) {
            throw new BusinessException(403, "账号已被封禁，无法编辑评论");
        }
        if (!"VISIBLE".equals(target.status())) {
            throw new BusinessException(400, "当前状态的评论不可编辑");
        }
        String contentHtml = sanitizer.sanitize(stripControls(content));
        String contentText = normalizeComment(sanitizer.toText(contentHtml));
        com.eypasoft.euframe.common.utils.SensitiveWordMatcher.of(settings).requireClean(contentText, "评论内容");
        InteractionPersistencePort.CommentRecord updated = persistence
                .updateOwnComment(articleId, commentId, actorId, contentText, contentHtml)
                .orElseThrow(() -> new BusinessException(404, "评论不存在"));
        Map<Long, AuthorSummary> directory = authors.findByIds(collectUserIds(updated));
        return view(updated, directory, false);
    }

    @Override
    @Transactional
    public CommentView pinComment(long articleId, long commentId, long actorId) {
        requireActor(actorId);
        requireAccessible(articleId, actorId);
        if (commentId <= 0) {
            throw new BusinessException(400, "评论参数无效");
        }
        InteractionPersistencePort.ArticleSummary article = persistence.findArticleSummary(articleId)
                .orElseThrow(() -> new BusinessException(404, "文章不存在"));
        if (article.authorId() != actorId) {
            throw new BusinessException(403, "只有作品作者可以置顶评论");
        }
        InteractionPersistencePort.CommentState target = persistence.findCommentState(articleId, commentId)
                .orElseThrow(() -> new BusinessException(404, "评论不存在"));
        if ("DELETED".equals(target.status()) || "HIDDEN".equals(target.status())) {
            throw new BusinessException(404, "评论不存在");
        }
        if ("PENDING".equals(target.status())) {
            throw new BusinessException(400, "待审核评论不能置顶");
        }
        if (target.parentId() != null) {
            throw new BusinessException(400, "只能置顶一级评论");
        }
        InteractionPersistencePort.CommentRecord pinned = persistence.pinComment(articleId, commentId, actorId)
                .orElseThrow(() -> new BusinessException(404, "评论不存在"));
        Map<Long, AuthorSummary> directory = authors.findByIds(collectUserIds(pinned));
        return view(pinned, directory, false);
    }

    @Override
    @Transactional
    public CommentView unpinComment(long articleId, long commentId, long actorId) {
        requireActor(actorId);
        requireAccessible(articleId, actorId);
        if (commentId <= 0) {
            throw new BusinessException(400, "评论参数无效");
        }
        InteractionPersistencePort.ArticleSummary article = persistence.findArticleSummary(articleId)
                .orElseThrow(() -> new BusinessException(404, "文章不存在"));
        if (article.authorId() != actorId) {
            throw new BusinessException(403, "只有作品作者可以取消置顶评论");
        }
        InteractionPersistencePort.CommentState target = persistence.findCommentState(articleId, commentId)
                .orElseThrow(() -> new BusinessException(404, "评论不存在"));
        if ("DELETED".equals(target.status()) || "HIDDEN".equals(target.status())) {
            throw new BusinessException(404, "评论不存在");
        }
        if (target.parentId() != null) {
            throw new BusinessException(400, "只能取消置顶一级评论");
        }
        InteractionPersistencePort.CommentRecord unpinned = persistence.unpinComment(articleId, commentId, actorId)
                .orElseThrow(() -> new BusinessException(404, "评论不存在"));
        Map<Long, AuthorSummary> directory = authors.findByIds(collectUserIds(unpinned));
        return view(unpinned, directory, false);
    }

    @Override
    @Transactional(readOnly = true)
    public CommentPage getChildren(long articleId, long rootId, Long actorId, Long cursor, int size) {
        requireAccessible(articleId, actorId);
        var root = persistence.findVisibleComment(articleId, rootId)
                .filter(comment -> comment.parentId() == null)
                .orElseThrow(() -> new BusinessException(404, "主评论不存在"));
        Set<Long> excludedAuthorIds = userBlocks.blockedUserIdsForViewer(actorId);
        if (!excludedAuthorIds.isEmpty()
                && (root.guestAuthorName() == null || root.guestAuthorName().isBlank())
                && excludedAuthorIds.contains(root.userId())) {
            throw new BusinessException(404, "主评论不存在");
        }
        if (cursor != null && cursor <= 0) throw new BusinessException(400, "评论游标无效");
        long queryActorId = actorId == null ? -1 : actorId;
        int safeSize = Math.max(1, Math.min(size, 50));
        var slice = excludedAuthorIds.isEmpty()
                ? persistence.findChildren(articleId, root.id(), queryActorId, cursor, safeSize)
                : persistence.findChildren(articleId, root.id(), queryActorId, cursor, safeSize, excludedAuthorIds);
        var directory = authors.findByIds(collectUserIds(slice));
        return new CommentPage(slice.roots().stream().map(comment -> view(comment, directory)).toList(),
                slice.nextCursor() == null ? null : slice.nextCursor().toString(), slice.hasMore());
    }

    @Override
    @Transactional(readOnly = true)
    public CommentView getThreadContaining(long articleId, long commentId, Long actorId) {
        requireAccessible(articleId, actorId);
        long queryActorId = actorId == null ? -1 : actorId;
        Set<Long> excludedAuthorIds = userBlocks.blockedUserIdsForViewer(actorId);
        var root = (excludedAuthorIds.isEmpty()
                ? persistence.findThreadContaining(articleId, commentId, queryActorId)
                : persistence.findThreadContaining(articleId, commentId, queryActorId, excludedAuthorIds))
                .orElseThrow(() -> new BusinessException(404, "评论不存在"));
        return view(root, authors.findByIds(collectUserIds(root)));
    }

    /**
     * 提及名单由客户端提交，必须当作不可信输入：去重、丢掉自己、按上限截断，
     * 再用目录端口过一遍确认用户真实存在——否则就成了给任意 id 发通知的入口。
     */
    private List<Long> resolveMentions(List<Long> requested, long actorId) {
        if (requested.isEmpty()) return List.of();
        LinkedHashSet<Long> candidates = new LinkedHashSet<>();
        for (Long id : requested) {
            if (id == null || id <= 0 || id == actorId) continue;
            candidates.add(id);
            if (candidates.size() >= MAX_MENTIONS) break;
        }
        if (candidates.isEmpty()) return List.of();
        Map<Long, AuthorSummary> known = authors.findByIds(candidates);
        return candidates.stream().filter(known::containsKey).toList();
    }

    private void notifyCommentParticipants(
            long articleId,
            long actorId,
            InteractionPersistencePort.CommentTarget parent,
            Long replyToUserId,
            boolean replyTargetIsLegacyGuest,
            InteractionPersistencePort.CommentRecord created,
            Map<Long, AuthorSummary> directory
    ) {
        InteractionPersistencePort.ArticleSummary article = persistence.findArticleSummary(articleId).orElse(null);
        boolean hasArticleAuthor = article != null && article.authorId() > 0 && article.authorId() != actorId;
        boolean hasReplyTargets = parent != null || (replyToUserId != null && replyToUserId > 0);
        if (created.mentionUserIds().isEmpty() && !hasArticleAuthor && !hasReplyTargets) {
            return;
        }
        String actorName = directory.get(actorId) == null
                ? "用户" + actorId : directory.get(actorId).displayName();
        Map<String, String> payload = Map.of(
                "articleTitle", article == null ? "" : nullToEmpty(article.title()),
                "articleType", article == null ? "" : nullToEmpty(article.articleType()),
                "commentId", Long.toString(created.id()),
                "excerpt", excerpt(created.content()),
                "actorName", actorName
        );
        Set<Long> notified = new LinkedHashSet<>();
        notified.add(actorId);
        for (Long recipient : created.mentionUserIds()) {
            if (recipient != null && recipient > 0 && notified.add(recipient)) {
                notifications.publish(new CommentNotificationPort.CommentNotification(
                        recipient, COMMENT_MENTION_TYPE, actorId, articleId, payload,
                        COMMENT_MENTION_TYPE + ":" + created.id() + ":" + recipient
                ));
            }
        }
        if (replyToUserId != null && replyToUserId > 0 && !replyTargetIsLegacyGuest && notified.add(replyToUserId)) {
            notifications.publish(new CommentNotificationPort.CommentNotification(
                    replyToUserId, COMMENT_REPLY_TYPE, actorId, articleId, payload,
                    COMMENT_REPLY_TYPE + ":" + created.id() + ":" + replyToUserId
            ));
        }
        if (parent != null && (parent.guestAuthorName() == null || parent.guestAuthorName().isBlank())
                && parent.userId() > 0 && notified.add(parent.userId())) {
            notifications.publish(new CommentNotificationPort.CommentNotification(
                    parent.userId(), COMMENT_REPLY_TYPE, actorId, articleId, payload,
                    COMMENT_REPLY_TYPE + ":" + created.id() + ":" + parent.userId()
            ));
        }
        if (hasArticleAuthor && notified.add(article.authorId())) {
            notifications.publish(new CommentNotificationPort.CommentNotification(
                    article.authorId(), COMMENT_TYPE, actorId, articleId, payload,
                    COMMENT_TYPE + ":" + created.id() + ":" + article.authorId()
            ));
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String excerpt(String content) {
        return content.length() <= NOTIFY_EXCERPT_LENGTH
                ? content : content.substring(0, NOTIFY_EXCERPT_LENGTH) + "…";
    }

    @Override
    public boolean addCommentLike(long articleId, long commentId, long actorId) {
        requireActor(actorId);
        requireAccessible(articleId, actorId);
        InteractionPersistencePort.CommentTarget target = persistence.findVisibleComment(articleId, commentId)
                .orElseThrow(() -> new BusinessException(404, "评论不存在"));
        // 被屏蔽的评论别人已经看不到了，不能再点赞；取消已有的赞不受影响
        if (!target.authorInGoodStanding()) throw new BusinessException(403, "作者已被封禁，内容已屏蔽");
        if (persistence.addCommentLike(articleId, commentId, actorId)) {
            notifyCommentLiked(articleId, target, actorId);
        }
        return true;
    }

    /** 作品点赞通知：只在首次点上且非作者本人时发，dedupeKey 保证同一人对同一作品只提醒一次。 */
    private void notifyArticleLiked(long articleId, long actorId) {
        InteractionPersistencePort.ArticleSummary article = persistence.findArticleSummary(articleId).orElse(null);
        if (article == null || article.authorId() <= 0 || article.authorId() == actorId) {
            return;
        }
        Map<String, String> payload = Map.of(
                "articleTitle", nullToEmpty(article.title()),
                "articleType", nullToEmpty(article.articleType()),
                "actorName", resolveActorName(actorId)
        );
        notifications.publish(new CommentNotificationPort.CommentNotification(
                article.authorId(),
                ARTICLE_LIKE_TYPE,
                actorId,
                articleId,
                payload,
                ARTICLE_LIKE_TYPE + ":" + articleId + ":" + actorId
        ));
    }

    /** 评论点赞通知：只在首次点上且非评论作者本人（亦非历史游客评论）时发，dedupeKey 保证只提醒一次。 */
    private void notifyCommentLiked(long articleId, InteractionPersistencePort.CommentTarget target, long actorId) {
        if ((target.guestAuthorName() != null && !target.guestAuthorName().isBlank())
                || target.userId() <= 0 || target.userId() == actorId) {
            return;
        }
        InteractionPersistencePort.ArticleSummary article = persistence.findArticleSummary(articleId).orElse(null);
        Map<String, String> payload = Map.of(
                "articleTitle", article == null ? "" : nullToEmpty(article.title()),
                "articleType", article == null ? "" : nullToEmpty(article.articleType()),
                "commentId", Long.toString(target.id()),
                "excerpt", excerpt(nullToEmpty(target.content())),
                "actorName", resolveActorName(actorId)
        );
        notifications.publish(new CommentNotificationPort.CommentNotification(
                target.userId(),
                COMMENT_LIKE_TYPE,
                actorId,
                articleId,
                payload,
                COMMENT_LIKE_TYPE + ":" + target.id() + ":" + actorId
        ));
    }

    private String resolveActorName(long actorId) {
        Map<Long, AuthorSummary> directory = authors.findByIds(Set.of(actorId));
        AuthorSummary actor = directory == null ? null : directory.get(actorId);
        return actor == null ? "用户" + actorId : actor.displayName();
    }

    @Override
    public boolean removeCommentLike(long articleId, long commentId, long actorId) {
        requireActor(actorId);
        requireAccessible(articleId, actorId);
        if (!persistence.findVisibleComment(articleId, commentId).isPresent()) {
            throw new BusinessException(404, "评论不存在");
        }
        persistence.removeCommentLike(articleId, commentId, actorId);
        return false;
    }

    @Override
    @Transactional(readOnly = true)
    public UserCommentPage getUserComments(long userId, Long viewerId, int page, int size) {
        requireActor(userId);
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(size, 50));
        int offset = Math.multiplyExact(safePage - 1, safeSize);
        InteractionPersistencePort.UserCommentSlice slice = persistence.findUserComments(userId, offset, safeSize, viewers.audience(viewerId));
        int totalPages = slice.total() == 0 ? 0 : (int) Math.ceil((double) slice.total() / safeSize);

        Set<Long> articleIds = new LinkedHashSet<>();
        Set<Long> replyUserIds = new LinkedHashSet<>();
        for (InteractionPersistencePort.UserCommentRecord item : slice.items()) {
            articleIds.add(item.articleId());
            if (item.guestReplyToName() == null && item.replyToUserId() != null && item.replyToUserId() > 0) {
                replyUserIds.add(item.replyToUserId());
            }
        }
        Map<Long, CommentArticleSnapshotPort.ArticleSnapshot> snapshots = articleIds.isEmpty()
                ? Map.of() : articleSnapshots.findByIds(articleIds, viewerId);
        Map<Long, AuthorSummary> replyDirectory = replyUserIds.isEmpty()
                ? Map.of() : authors.findByIds(replyUserIds);

        var content = slice.items().stream().map(item -> {
            CommentArticleSnapshotPort.ArticleSnapshot snapshot = snapshots.get(item.articleId());
            String replyToUser = item.guestReplyToName();
            if (replyToUser == null && item.replyToUserId() != null) {
                AuthorSummary replyAuthor = replyDirectory.get(item.replyToUserId());
                replyToUser = replyAuthor == null ? null : replyAuthor.displayName();
            }
            return new UserCommentView(
                    item.id(),
                    item.content(),
                    item.createdAt(),
                    item.articleId(),
                    item.articleTitle(),
                    item.articleType(),
                    snapshot == null ? null : snapshot.coverUrl(),
                    snapshot == null ? null : snapshot.summary(),
                    snapshot == null ? null : snapshot.authorName(),
                    item.likeCount(),
                    replyToUser,
                    item.replyExcerpt()
            );
        }).toList();
        return new UserCommentPage(
                content, slice.total(), totalPages, safePage - 1, safeSize,
                safePage == 1, totalPages == 0 || safePage >= totalPages,
                content.isEmpty(), content.size()
        );
    }

    private void requireAccessible(long articleId, Long actorId) {
        if (articleId <= 0 || !access.canInteract(articleId, actorId)) {
            throw new BusinessException(404, "文章不存在或不可交互");
        }
    }

    private static void requireActor(long actorId) {
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
    }

    /** 控制字符（零宽、双向覆写这些）在净化前就要剥掉，白名单只管标签管不到它们。 */
    private static String stripControls(String value) {
        if (value == null) throw new BusinessException("评论内容不能为空");
        return FORBIDDEN_CONTROLS.matcher(value).replaceAll("");
    }

    /** 长度按纯文本投影算：贴一张图的 HTML 很长，但读者看到的就是一张图。 */
    private static String normalizeComment(String text) {
        String normalized = text == null ? "" : text.trim();
        if (normalized.isBlank()) throw new BusinessException("评论内容不能为空");
        if (normalized.length() > 2000) throw new BusinessException("评论内容不能超过 2000 个字符");
        return normalized;
    }

    private static Set<Long> collectUserIds(InteractionPersistencePort.CommentSlice slice) {
        Set<Long> ids = new LinkedHashSet<>();
        slice.roots().forEach(comment -> collectUserIds(comment, ids));
        return ids;
    }

    private static Set<Long> collectUserIds(InteractionPersistencePort.CommentRecord comment) {
        Set<Long> ids = new LinkedHashSet<>();
        collectUserIds(comment, ids);
        return ids;
    }

    private static void collectUserIds(InteractionPersistencePort.CommentRecord comment, Set<Long> ids) {
        ids.add(comment.userId());
        if (comment.replyToUserId() != null) ids.add(comment.replyToUserId());
        // 被 @ 的人也要进目录：视图要回显他们的昵称，前端才能把 "@昵称" 高亮成链接
        ids.addAll(comment.mentionUserIds());
        comment.children().forEach(child -> collectUserIds(child, ids));
    }

    private static CommentView view(
            InteractionPersistencePort.CommentRecord comment,
            Map<Long, AuthorSummary> directory
    ) {
        return view(comment, directory, false);
    }

    private static CommentView view(
            InteractionPersistencePort.CommentRecord comment,
            Map<Long, AuthorSummary> directory,
            boolean pending
    ) {
        AuthorSummary author = directory.get(comment.userId());
        AuthorSummary reply = comment.replyToUserId() == null
                ? null : directory.get(comment.replyToUserId());
        // 封禁账号的评论：楼层照留（别人对它的回复还要有着落），内容换成屏蔽提示
        boolean masked = !comment.authorInGoodStanding();
        // 老站游客：署名用他当时填的昵称，不用承接这批评论的占位账号的昵称；游客没有头像
        boolean authorGuest = comment.guestAuthorName() != null;
        boolean replyToGuest = comment.guestReplyToName() != null;
        String authorName = authorGuest ? comment.guestAuthorName()
                : author == null ? "用户" + comment.userId() : author.displayName();
        String avatarUrl = authorGuest || author == null || author.avatarUrl() == null ? "" : author.avatarUrl();
        Integer authorLevel = authorGuest || author == null ? null : author.level();
        String replyToName = replyToGuest ? comment.guestReplyToName() : reply == null ? null : reply.displayName();
        return new CommentView(
                Long.toString(comment.id()), Long.toString(comment.userId()), authorName, avatarUrl,
                masked ? "" : comment.content(), masked ? "" : comment.contentHtml(),
                comment.createdAt(), comment.likeCount(), comment.liked(),
                comment.replyToUserId() == null ? null : Long.toString(comment.replyToUserId()),
                replyToName,
                masked ? List.of() : mentions(comment, directory),
                comment.children().stream().map(child -> view(child, directory, false)).toList(),
                masked, authorGuest, replyToGuest, pending, comment.childCount(), authorLevel,
                comment.pinned(), comment.editedAt()
        );
    }

    /** 提及的用户可能已注销：目录里查不到就不回显，前端那段文本保持普通文字。 */
    private static List<CommentMention> mentions(
            InteractionPersistencePort.CommentRecord comment,
            Map<Long, AuthorSummary> directory
    ) {
        if (comment.mentionUserIds().isEmpty()) return List.of();
        return comment.mentionUserIds().stream()
                .map(directory::get)
                .filter(java.util.Objects::nonNull)
                .map(author -> new CommentMention(Long.toString(author.id()), author.displayName()))
                .toList();
    }
}
