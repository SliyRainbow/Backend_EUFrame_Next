package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.PageSizePolicy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.moderation.application.port.in.SpeechGuard;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ForumReplyService implements ForumReplyUseCase {
    private static final int NOTIFY_EXCERPT_LENGTH = 80;

    private final ForumTopicPersistencePort topics;
    private final ForumReplyPersistencePort replies;
    private final ForumAuthorDirectoryPort authors;
    private final ForumContentSanitizerPort sanitizer;
    private final ForumGrowthPort growth;
    private final ForumNotificationPort notifications;
    private final ForumMentionNotifier mentions;
    private final UserSanctionQuery sanctions;
    private final ForumDiscussionAccess access;
    private final com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings;
    private final UserBlockDirectory userBlocks;

    public ForumReplyService(ForumTopicPersistencePort topics,
                             ForumReplyPersistencePort replies,
                             ForumAuthorDirectoryPort authors,
                             ForumContentSanitizerPort sanitizer,
                             ForumGrowthPort growth,
                             ForumNotificationPort notifications,
                             ForumMentionNotifier mentions,
                             UserSanctionQuery sanctions, ForumDiscussionAccess access) {
        this(topics, replies, authors, sanitizer, growth, notifications, mentions, sanctions, access,
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS, UserBlockDirectory.NONE);
    }

    public ForumReplyService(ForumTopicPersistencePort topics,
                             ForumReplyPersistencePort replies,
                             ForumAuthorDirectoryPort authors,
                             ForumContentSanitizerPort sanitizer,
                             ForumGrowthPort growth,
                             ForumNotificationPort notifications,
                             ForumMentionNotifier mentions,
                             UserSanctionQuery sanctions,
                             ForumDiscussionAccess access,
                             com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings) {
        this(topics, replies, authors, sanitizer, growth, notifications, mentions, sanctions, access,
                runtimeSettings, UserBlockDirectory.NONE);
    }

    @Autowired
    public ForumReplyService(ForumTopicPersistencePort topics,
                             ForumReplyPersistencePort replies,
                             ForumAuthorDirectoryPort authors,
                             ForumContentSanitizerPort sanitizer,
                             ForumGrowthPort growth,
                             ForumNotificationPort notifications,
                             ForumMentionNotifier mentions,
                             UserSanctionQuery sanctions,
                             ForumDiscussionAccess access,
                             com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings,
                             UserBlockDirectory userBlocks) {
        this.topics = topics;
        this.replies = replies;
        this.authors = authors;
        this.sanitizer = sanitizer;
        this.growth = growth;
        this.notifications = notifications;
        this.mentions = mentions;
        this.sanctions = sanctions;
        this.access = access;
        this.runtimeSettings = runtimeSettings == null
                ? com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS
                : runtimeSettings;
        this.userBlocks = userBlocks == null ? UserBlockDirectory.NONE : userBlocks;
    }

    /** 帖子顶部"精彩回复"最多展示几条 */
    private static final int HIGHLIGHT_LIMIT = 3;
    /** 每个主楼默认带出的楼中楼条数，其余由"展开全部"按需拉取 */
    private static final int CHILD_PREVIEW = 3;

    @Override
    @Transactional(readOnly = true)
    public ReplyPage listReplies(long topicId, Long cursor, int size, ReplySort sort, boolean authorOnly, Long viewerId) {
        TopicRecord topic = requireTopic(topicId, false);
        boolean moderator = access.requireReadable(topic, viewerId).moderator();
        int limit = PageSizePolicy.PUBLIC.resolve(size);

        Long authorFilter = authorOnly ? topic.authorId() : null;
        ReplySort sortMode = sort == null ? ReplySort.OLDEST : sort;
        Set<Long> excludedAuthorIds = userBlocks.blockedUserIdsForViewer(viewerId);
        List<ReplyRecord> floors = excludedAuthorIds.isEmpty()
                ? replies.listFloors(topicId, cursor, limit + 1, sortMode, authorFilter)
                : replies.listFloors(topicId, cursor, limit + 1, sortMode, authorFilter, excludedAuthorIds);
        boolean hasMore = floors.size() > limit;
        if (hasMore) floors = floors.subList(0, limit);

        Map<Long, List<ReplyRecord>> childrenByParent = loadChildren(floors, excludedAuthorIds);
        List<ReplyRecord> highlights = cursor == null
                ? (excludedAuthorIds.isEmpty()
                        ? replies.listHighlighted(topicId, HIGHLIGHT_LIMIT)
                        : replies.listHighlighted(topicId, HIGHLIGHT_LIMIT, excludedAuthorIds))
                : List.of();
        Map<Long, ReplyRecord> displayed = new java.util.LinkedHashMap<>();
        floors.forEach(reply -> displayed.put(reply.id(), reply));
        highlights.forEach(reply -> displayed.put(reply.id(), reply));
        List<ReplyRecord> displayedFloors = List.copyOf(displayed.values());
        Map<Long, AuthorSummary> authorMap = loadAuthors(displayedFloors, childrenByParent);
        Long acceptedReplyId = topic.acceptedReplyId();
        Set<Long> likedIds = loadLikedIds(viewerId, displayedFloors, childrenByParent);

        final List<ReplyRecord> page = floors;
        Map<Long, Long> childCounts = loadChildCounts(page, highlights, childrenByParent, excludedAuthorIds);
        List<ReplyView> items = page.stream()
                .map(floor -> toView(floor, childrenByParent.getOrDefault(floor.id(), List.of()),
                        authorMap, acceptedReplyId, likedIds, childCounts.getOrDefault(floor.id(), 0L), moderator))
                .toList();
        String nextCursor = hasMore && !page.isEmpty() ? String.valueOf(page.getLast().id()) : null;

        // 精彩回复只在第一页给：它是整帖的切面，跟着翻页重复没有意义
        List<ReplyView> highlighted = highlights.stream()
                .map(reply -> toView(reply, List.of(), authorMap, acceptedReplyId, likedIds,
                        childCounts.getOrDefault(reply.id(), 0L), moderator))
                .toList();
        return new ReplyPage(items, highlighted, nextCursor, hasMore);
    }

    @Override
    @Transactional(readOnly = true)
    public ChildPage listChildren(long topicId, long parentReplyId, Long cursor, int size, Long viewerId) {
        boolean moderator = access.requireReadable(requireTopic(topicId, false), viewerId).moderator();
        ReplyRecord parent = replies.findPublishedById(parentReplyId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        if (parent.topicId() != topicId || parent.parentReplyId() != null) {
            throw new BusinessException(400, "只能展开本帖主楼下的回复");
        }
        Set<Long> excludedAuthorIds = userBlocks.blockedUserIdsForViewer(viewerId);
        if (excludedAuthorIds.contains(parent.authorId())) {
            throw new BusinessException(404, "回复不存在");
        }
        int limit = PageSizePolicy.PUBLIC.resolve(size);
        List<ReplyRecord> rows = excludedAuthorIds.isEmpty()
                ? replies.listChildrenPage(parentReplyId, cursor, limit + 1)
                : replies.listChildrenPage(parentReplyId, cursor, limit + 1, excludedAuthorIds);
        boolean hasMore = rows.size() > limit;
        List<ReplyRecord> page = hasMore ? rows.subList(0, limit) : rows;

        Map<Long, AuthorSummary> authorMap = loadAuthors(page, Map.of());
        Set<Long> likedIds = loadLikedIds(viewerId, page, Map.of());
        List<ReplyView> items = page.stream()
                .map(child -> toView(child, List.of(), authorMap, null, likedIds, 0L, moderator))
                .toList();
        String nextCursor = hasMore && !page.isEmpty() ? String.valueOf(page.getLast().id()) : null;
        return new ChildPage(items, nextCursor, hasMore);
    }

    @Override
    @Transactional
    public ReplyView createReply(long topicId, long authorId, CreateReply command) {
        SpeechGuard.requireCanSpeak(sanctions, authorId);
        TopicRecord topic = requireTopic(topicId, true);
        access.requireReadable(topic, authorId);
        if (topic.authorId() > 0 && topic.authorId() != authorId
                && userBlocks.isBlocked(topic.authorId(), authorId)) {
            throw new BusinessException(403, "forum.blocked_by_author", "对方已将你拉黑，无法回复");
        }
        String contentHtml = sanitizer.sanitize(command.content());
        String plainText = sanitizer.toExcerpt(contentHtml, Integer.MAX_VALUE);
        if (plainText.isEmpty()) {
            throw new BusinessException(400, "回复内容不能为空");
        }
        if (contentHtml.length() > 50_000) {
            throw new BusinessException(400, "回复内容过长");
        }
        com.eypasoft.euframe.common.utils.SensitiveWordMatcher.of(runtimeSettings).requireClean(plainText, "回复内容");

        ReplyRecord parent = command.parentReplyId() == null ? null : requireParent(topicId, command.parentReplyId());
        if (parent != null && parent.authorId() > 0 && parent.authorId() != authorId
                && userBlocks.isBlocked(parent.authorId(), authorId)) {
            throw new BusinessException(403, "forum.blocked_by_author", "对方已将你拉黑，无法回复");
        }
        Long replyToUserId = command.replyToUserId();
        if (replyToUserId != null && replyToUserId > 0 && replyToUserId != authorId
                && (parent == null || replyToUserId != parent.authorId())
                && userBlocks.isBlocked(replyToUserId, authorId)) {
            throw new BusinessException(403, "forum.blocked_by_author", "对方已将你拉黑，无法回复");
        }
        ReplyRecord created = parent == null
                ? insertFloor(topicId, authorId, contentHtml)
                : replies.insertChild(topicId, parent.id(), authorId, command.replyToUserId(), contentHtml)
                        .orElseThrow(() -> new BusinessException(400, "帖子已锁定，无法回复"));

        growth.fireTask(authorId, ForumGrowthPort.TASK_REPLY);
        // 回复是热度的第二大权重（×5），发完就刷一次，别等 10 分钟的定时任务
        topics.syncHotScore(topicId);
        notifyReply(topic, parent, created, contentHtml);

        Map<Long, AuthorSummary> authorMap = loadAuthors(List.of(created), Map.of());
        return toView(created, List.of(), authorMap, null, Set.of(), 0L, false);
    }

    @Override
    @Transactional
    public void deleteOwnReply(long topicId, long replyId, long actorId) {
        ReplyRecord reply = replies.findPublishedById(replyId)
                .filter(r -> r.topicId() == topicId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        if (reply.authorId() != actorId) {
            throw new BusinessException(403, "只能删除自己的回复");
        }
        Long acceptedReplyId = topics.findByIdForUpdate(topicId).map(TopicRecord::acceptedReplyId).orElse(null);
        if (acceptedReplyId != null && acceptedReplyId == replyId) {
            throw new BusinessException(400, "已被采纳的回复不能删除");
        }
        replies.softDeleteWithChildren(replyId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
    }

    @Override
    @Transactional
    public ReplyView editOwnReply(long topicId, long replyId, long actorId, String content) {
        SpeechGuard.requireCanSpeak(sanctions, actorId);
        TopicRecord topic = requireTopic(topicId, true);
        access.requireReadable(topic, actorId);
        ReplyRecord existing = replies.findPublishedById(replyId)
                .filter(r -> r.topicId() == topicId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        if (existing.authorId() != actorId) {
            throw new BusinessException(403, "只能编辑自己的回复");
        }
        if (!existing.authorInGoodStanding()) {
            throw new BusinessException(403, "账号已被封禁，无法编辑回复");
        }
        String contentHtml = sanitizer.sanitize(content);
        String plainText = sanitizer.toExcerpt(contentHtml, Integer.MAX_VALUE);
        if (plainText.isEmpty()) {
            throw new BusinessException(400, "回复内容不能为空");
        }
        if (contentHtml.length() > 50_000) {
            throw new BusinessException(400, "回复内容过长");
        }
        com.eypasoft.euframe.common.utils.SensitiveWordMatcher.of(runtimeSettings).requireClean(plainText, "回复内容");
        ReplyRecord updated = replies.updateContent(topicId, replyId, contentHtml)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        Map<Long, AuthorSummary> authorMap = loadAuthors(List.of(updated), Map.of());
        Set<Long> likedIds = loadLikedIds(actorId, List.of(updated), Map.of());
        long childCount = updated.parentReplyId() == null
                ? replies.countChildren(List.of(updated.id())).getOrDefault(updated.id(), 0L)
                : 0L;
        return toView(updated, List.of(), authorMap, topic.acceptedReplyId(), likedIds, childCount, false);
    }

    /**
     * 回帖通知：主楼 → 楼主；楼中楼 → 被回复楼层作者（及显式 @ 的目标用户）。
     * 正文里 @ 到的其他人再补一轮提及通知。自己回自己不通知；多个接收者去重。
     */
    private void notifyReply(TopicRecord topic, ReplyRecord parent, ReplyRecord created, String contentHtml) {
        String excerpt = sanitizer.toExcerpt(sanitizer.stripHiddenBlocks(contentHtml), NOTIFY_EXCERPT_LENGTH);
        Map<String, String> payload = Map.of("topicTitle", topic.title(), "excerpt", excerpt);
        Set<Long> notified = new LinkedHashSet<>();
        List<ForumNotification> batch = new ArrayList<>();
        if (parent == null) {
            if (topic.authorId() != created.authorId() && notified.add(topic.authorId())) {
                batch.add(new ForumNotification(
                        topic.authorId(), ForumNotificationPort.TYPE_REPLY, created.authorId(), topic.id(), payload));
            }
        } else {
            if (parent.authorId() != created.authorId() && notified.add(parent.authorId())) {
                batch.add(new ForumNotification(
                        parent.authorId(), ForumNotificationPort.TYPE_REPLY_CHILD,
                        created.authorId(), topic.id(), payload));
            }
            Long replyTo = created.replyToUserId();
            if (replyTo != null && replyTo != created.authorId() && notified.add(replyTo)) {
                batch.add(new ForumNotification(
                        replyTo, ForumNotificationPort.TYPE_REPLY_CHILD, created.authorId(), topic.id(), payload));
            }
        }
        batch.addAll(mentions.buildMentionNotifications(contentHtml, created.authorId(), topic.id(),
                "REPLY:" + created.id(), payload, notified));
        if (!batch.isEmpty()) {
            notifications.publishAll(batch);
        }
    }

    private ReplyRecord requireParent(long topicId, long parentReplyId) {
        ReplyRecord parent = replies.findPublishedById(parentReplyId)
                .orElseThrow(() -> new BusinessException(404, "要回复的楼层不存在"));
        if (parent.topicId() != topicId || parent.parentReplyId() != null) {
            // 楼中楼只允许挂在主楼下面一层
            throw new BusinessException(400, "只能回复本帖的主楼层");
        }
        return parent;
    }

    @Override
    @Transactional
    public ReactionStatus setReplyReaction(long topicId, long replyId, long userId, boolean active) {
        access.requireReadable(requireTopic(topicId, true), userId);
        ReplyRecord reply = replies.findPublishedById(replyId)
                .filter(r -> r.topicId() == topicId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        boolean liked = replies.hasReplyReaction(reply.id(), userId);
        if (active == liked) return new ReactionStatus(active, reply.reactionCount());
        if (active) BannedAuthorContent.requireInteractive(reply.authorInGoodStanding());
        var count = !active
                ? replies.removeReplyReaction(reply.id(), userId)
                : replies.addReplyReaction(reply.id(), userId);
        ReactionStatus status = count
                .map(value -> new ReactionStatus(active, value))
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        if (status.active()) {
            notifyReplyLiked(topicId, reply, userId);
        }
        return status;
    }

    /** 点赞通知：只在"点上"时发，dedupeKey 保证同一人对同一条回复永远只提醒一次。 */
    private void notifyReplyLiked(long topicId, ReplyRecord reply, long actorId) {
        if (reply.authorId() == actorId) return;
        String title = topics.findById(topicId).map(TopicRecord::title).orElse("");
        notifications.publish(new ForumNotification(
                reply.authorId(), ForumNotificationPort.TYPE_REPLY_LIKE, actorId, topicId,
                Map.of("topicTitle", title,
                        "excerpt", sanitizer.toExcerpt(reply.contentHtml(), NOTIFY_EXCERPT_LENGTH)),
                ForumNotificationPort.TYPE_REPLY_LIKE + ":" + reply.id() + ":" + actorId));
    }

    private Set<Long> loadLikedIds(Long viewerId, List<ReplyRecord> floors,
                                   Map<Long, List<ReplyRecord>> childrenByParent) {
        if (viewerId == null || viewerId <= 0) return Set.of();
        List<Long> ids = new ArrayList<>();
        floors.forEach(floor -> ids.add(floor.id()));
        childrenByParent.values().forEach(children -> children.forEach(child -> ids.add(child.id())));
        return replies.findReactedReplyIds(viewerId, ids);
    }

    private ReplyRecord insertFloor(long topicId, long authorId, String contentHtml) {
        return replies.insertFloor(topicId, authorId, contentHtml)
                .orElseThrow(() -> new BusinessException(400, "帖子已锁定，无法回复"));
    }

    /** forWrite=true 时要求 PUBLISHED（待审/隐藏帖不可回复）；读操作放宽到"存在且未删除"。 */
    private TopicRecord requireTopic(long topicId, boolean forWrite) {
        // Reply creation/deletion and answer acceptance serialize on the topic,
        // before checking parent visibility or the accepted-answer pointer.
        TopicRecord topic = (forWrite ? topics.findByIdForUpdate(topicId) : topics.findById(topicId))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        if ("DELETED".equals(topic.status()) || (forWrite && !"PUBLISHED".equals(topic.status()))) {
            throw new BusinessException(404, "帖子不存在或不可回复");
        }
        return topic;
    }

    private Map<Long, List<ReplyRecord>> loadChildren(List<ReplyRecord> floors, Set<Long> excludedAuthorIds) {
        if (floors.isEmpty()) return Map.of();
        List<Long> floorIds = floors.stream().map(ReplyRecord::id).toList();
        List<ReplyRecord> children = excludedAuthorIds.isEmpty()
                ? replies.listChildren(floorIds, CHILD_PREVIEW)
                : replies.listChildren(floorIds, CHILD_PREVIEW, excludedAuthorIds);
        Map<Long, List<ReplyRecord>> grouped = new java.util.LinkedHashMap<>();
        for (ReplyRecord child : children) {
            grouped.computeIfAbsent(child.parentReplyId(), k -> new ArrayList<>()).add(child);
        }
        return grouped;
    }

    private Map<Long, Long> loadChildCounts(List<ReplyRecord> floors,
                                            List<ReplyRecord> highlights,
                                            Map<Long, List<ReplyRecord>> childrenByParent,
                                            Set<Long> excludedAuthorIds) {
        Map<Long, Long> childCounts = new HashMap<>();
        Set<Long> floorIds = new HashSet<>(floors.size());
        Set<Long> idsToCount = new LinkedHashSet<>();
        for (ReplyRecord floor : floors) {
            floorIds.add(floor.id());
            int previewCount = childrenByParent.getOrDefault(floor.id(), List.of()).size();
            if (previewCount < CHILD_PREVIEW) {
                childCounts.put(floor.id(), (long) previewCount);
            } else {
                idsToCount.add(floor.id());
            }
        }
        for (ReplyRecord highlight : highlights) {
            if (!floorIds.contains(highlight.id())) {
                idsToCount.add(highlight.id());
            }
        }
        if (!idsToCount.isEmpty()) {
            List<Long> queryIds = List.copyOf(idsToCount);
            Map<Long, Long> queried = excludedAuthorIds.isEmpty()
                    ? replies.countChildren(queryIds)
                    : replies.countChildren(queryIds, excludedAuthorIds);
            childCounts.putAll(queried);
        }
        return childCounts;
    }

    private Map<Long, AuthorSummary> loadAuthors(List<ReplyRecord> floors,
                                                 Map<Long, List<ReplyRecord>> childrenByParent) {
        Set<Long> ids = new HashSet<>();
        for (ReplyRecord floor : floors) collectUserIds(floor, ids);
        for (List<ReplyRecord> children : childrenByParent.values()) {
            for (ReplyRecord child : children) collectUserIds(child, ids);
        }
        return authors.findByIds(ids);
    }

    private static void collectUserIds(ReplyRecord reply, Set<Long> ids) {
        ids.add(reply.authorId());
        if (reply.replyToUserId() != null) ids.add(reply.replyToUserId());
    }

    /** moderator：查看者能治理本版块，封禁作者的楼层给他看原文 */
    private ReplyView toView(ReplyRecord reply, List<ReplyRecord> children,
                             Map<Long, AuthorSummary> authorMap, Long acceptedReplyId, Set<Long> likedIds,
                             long childCount, boolean moderator) {
        boolean masked = BannedAuthorContent.masked(reply.authorInGoodStanding(), moderator);
        String replyToUserId = null;
        String replyToUserName = null;
        if (reply.replyToUserId() != null) {
            replyToUserId = String.valueOf(reply.replyToUserId());
            replyToUserName = ForumViewMapper.toAuthor(reply.replyToUserId(), authorMap.get(reply.replyToUserId()))
                    .displayName();
        }
        return new ReplyView(
                String.valueOf(reply.id()),
                reply.floorNo(),
                ForumViewMapper.toAuthor(reply.authorId(), authorMap.get(reply.authorId())),
                masked ? "" : reply.contentHtml(),
                replyToUserId,
                replyToUserName,
                acceptedReplyId != null && acceptedReplyId == reply.id(),
                reply.reactionCount(),
                likedIds.contains(reply.id()),
                reply.highlighted(),
                childCount,
                reply.createdAt(),
                children.stream().map(child -> toView(child, List.of(), authorMap, null, likedIds, 0L, moderator)).toList(),
                !reply.authorInGoodStanding(),
                masked,
                reply.editedAt()
        );
    }
}
