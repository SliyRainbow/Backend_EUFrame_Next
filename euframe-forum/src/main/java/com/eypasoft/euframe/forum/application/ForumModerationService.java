package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.PageSizePolicy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.forum.api.ManageForumUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort.AdminBoardRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.AdminReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumRevisionImagePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicHistoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicContentPatch;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Locale;

/**
 * 论坛管理端用例实现。处置动作与状态变更同事务写 forum.moderation_event 审计；
 * 审核结果通过通知端口回传作者。
 */
@Service
public class ForumModerationService implements ManageForumUseCase {
    private static final Set<String> BOARD_STATUSES = Set.of("ACTIVE", "HIDDEN");
    /** 与 V28 的 CHECK 约束一致 */
    private static final Set<String> BOARD_VIEW_ACCESS = Set.of("PUBLIC", "SIGNIN", "VIP");
    private static final Set<String> BOARD_POST_ACCESS = Set.of("ALL", "SIGNIN", "VIP", "MODERATOR");
    private static final int MAX_TAGS = 5;
    private static final Set<String> TOPIC_VIEW_ACCESS = Set.of("PUBLIC", "SIGNIN", "REPLY", "VIP");
    private static final Set<String> TOPIC_STATUSES =
            Set.of("PUBLISHED", "PENDING", "REJECTED", "DELETED");
    private static final Set<String> PINNED_SCOPES = Set.of("NONE", "BOARD", "GLOBAL");
    /** 管理端可删除的状态（作者草稿不受管理端处置）。 */
    private static final Set<String> ADMIN_DELETABLE = Set.of("PUBLISHED", "PENDING", "REJECTED");

    private final ForumBoardPersistencePort boards;
    private final ForumTopicPersistencePort topics;
    private final ForumTagPersistencePort tags;
    private final ForumReplyPersistencePort replies;
    private final ForumModerationAuditPort audit;
    private final ForumTopicHistoryPort history;
    private final ForumAuthorDirectoryPort authors;
    private final ForumContentSanitizerPort sanitizer;
    private final ForumGrowthPort growth;
    private final ForumNotificationPort notifications;
    private final ForumMentionNotifier mentions;
    private final ForumRevisionImagePort revisionImages;

    ForumModerationService(ForumBoardPersistencePort boards,
                           ForumTopicPersistencePort topics,
                           ForumTagPersistencePort tags,
                           ForumReplyPersistencePort replies,
                           ForumModerationAuditPort audit,
                           ForumTopicHistoryPort history,
                           ForumAuthorDirectoryPort authors,
                           ForumContentSanitizerPort sanitizer,
                           ForumGrowthPort growth,
                           ForumNotificationPort notifications,
                           ForumMentionNotifier mentions,
                           ForumRevisionImagePort revisionImages) {
        this.boards = boards;
        this.topics = topics;
        this.tags = tags;
        this.replies = replies;
        this.audit = audit;
        this.history = history;
        this.authors = authors;
        this.sanitizer = sanitizer;
        this.growth = growth;
        this.notifications = notifications;
        this.mentions = mentions;
        this.revisionImages = revisionImages;
    }

    // ---------- 版块 ----------

    @Override
    @Transactional(readOnly = true)
    public List<ForumAdministrationView.Board> listBoards() {
        return boards.listAll().stream().map(ForumModerationService::toBoardView).toList();
    }

    @Override
    @Transactional
    public long createBoard(BoardUpsert command, long operatorId) {
        BoardUpsert normalized = normalizeBoard(command, true);
        long boardId = boards.insertBoard(toPersistence(normalized))
                .orElseThrow(() -> new BusinessException(400, "版块标识已存在"));
        audit.append("BOARD", boardId, operatorId, "CREATE", normalized.slug() + " " + normalized.name());
        return boardId;
    }

    @Override
    @Transactional
    public void updateBoard(long boardId, BoardUpsert command, long operatorId) {
        boards.findAnyById(boardId)
                .orElseThrow(() -> new BusinessException(404, "版块不存在"));
        BoardUpsert normalized = normalizeBoard(command, false);
        if (!boards.updateBoard(boardId, toPersistence(normalized))) {
            throw new BusinessException(400, "版块更新失败");
        }
        audit.append("BOARD", boardId, operatorId, "UPDATE",
                normalized.name() + " status=" + normalized.status());
    }

    // ---------- 版块分类 ----------

    @Override
    @Transactional(readOnly = true)
    public List<ForumAdministrationView.BoardCategory> listBoardCategories() {
        return boards.listCategories().stream()
                .map(row -> new ForumAdministrationView.BoardCategory(
                        row.id(), row.slug(), row.name(), row.sort(), row.boardCount()))
                .toList();
    }

    @Override
    @Transactional
    public long createBoardCategory(String slug, String name, int sort, long operatorId) {
        String normalizedSlug = slug == null ? "" : slug.trim().toLowerCase(Locale.ROOT);
        if (!normalizedSlug.matches("^[a-z][a-z0-9-]{1,62}$")) {
            throw new BusinessException(400, "分类标识需为 2-63 位小写字母/数字/连字符，且以字母开头");
        }
        String normalizedName = requireCategoryName(name);
        long id = boards.insertCategory(normalizedSlug, normalizedName, sort)
                .orElseThrow(() -> new BusinessException(400, "分类标识已存在"));
        audit.append("CATEGORY", id, operatorId, "CREATE", normalizedSlug + " " + normalizedName);
        return id;
    }

    @Override
    @Transactional
    public void updateBoardCategory(long id, String name, int sort, long operatorId) {
        if (!boards.updateCategory(id, requireCategoryName(name), sort)) {
            throw new BusinessException(404, "分类不存在");
        }
        audit.append("CATEGORY", id, operatorId, "UPDATE", name);
    }

    @Override
    @Transactional
    public void deleteBoardCategory(long id, long operatorId) {
        // 版块不会被连带删除：外键是 ON DELETE SET NULL，它们只是变回"未分类"
        if (!boards.deleteCategory(id)) throw new BusinessException(404, "分类不存在");
        audit.append("CATEGORY", id, operatorId, "DELETE", "");
    }

    private static String requireCategoryName(String name) {
        String normalized = name == null ? "" : name.trim();
        if (normalized.isEmpty() || normalized.length() > 64) {
            throw new BusinessException(400, "分类名称需在 1-64 字之间");
        }
        return normalized;
    }

    // ---------- 帖子 ----------

    @Override
    @Transactional(readOnly = true)
    public PageResult<ForumAdministrationView.TopicItem> listTopics(String status, Long boardId, String keyword,
                                                                    int page, int size) {
        String normalizedStatus = normalizeTopicStatus(status);
        String normalizedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        int pageSize = clampSize(size);
        int pageIndex = Math.max(0, page - 1);

        long total = topics.countForAdmin(normalizedStatus, boardId, normalizedKeyword);
        List<TopicRecord> rows = topics.pageForAdmin(normalizedStatus, boardId, normalizedKeyword,
                pageIndex * pageSize, pageSize);
        Map<Long, AuthorSummary> authorMap = authors.findByIds(
                rows.stream().map(TopicRecord::authorId).collect(Collectors.toSet()));
        List<ForumAdministrationView.TopicItem> items = rows.stream()
                .map(topic -> toTopicItem(topic, authorMap.get(topic.authorId())))
                .toList();
        return pageResult(items, total, pageIndex, pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ForumAdministrationView.TopicEvent> listTopicHistory(long topicId, int page, int size) {
        topics.findStatus(topicId).filter(TOPIC_STATUSES::contains)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        int pageIndex = Math.max(0, page - 1);
        int pageSize = clampSize(size);
        long offset = (long) pageIndex * pageSize;
        long total = history.countTopicEvents(topicId);
        if (offset >= total) return pageResult(List.of(), total, pageIndex, pageSize);

        var events = history.listTopicEvents(topicId, offset, pageSize);
        var operators = authors.findByIds(events.stream()
                .map(ForumTopicHistoryPort.TopicEvent::operatorId).collect(Collectors.toSet()));
        var items = events.stream().map(event -> new ForumAdministrationView.TopicEvent(
                event.id(), event.action(), event.detail(), resolveDisplayName(operators, event.operatorId()),
                event.createdAt())).toList();
        return pageResult(items, total, pageIndex, pageSize);
    }

    @Override
    @Transactional
    public void reviewTopic(long topicId, ReviewDecision decision, String reason, long operatorId) {
        TopicRecord topic = requireTopic(topicId);
        if (!"PENDING".equals(topic.status())) {
            throw new BusinessException(400, "该帖不在待审核状态");
        }
        String detail = normalizeDetail(reason);
        if (decision == ReviewDecision.APPROVE) {
            topics.changeStatus(topicId, Set.of("PENDING"), "PUBLISHED")
                    .orElseThrow(() -> new BusinessException(400, "审核失败，请刷新后重试"));
            audit.append("TOPIC", topicId, operatorId, "APPROVE", detail);
            growth.fireTask(topic.authorId(), ForumGrowthPort.TASK_POST);
            notifications.publish(new ForumNotification(
                    topic.authorId(), ForumNotificationPort.TYPE_TOPIC_APPROVED, null, topicId,
                    Map.of("topicTitle", topic.title())));
            mentions.notifyMentions(topic.contentHtml(), topic.authorId(), topicId,
                    "TOPIC:" + topicId, Map.of("topicTitle", topic.title()), Set.of(topic.authorId()));
        } else {
            topics.changeStatus(topicId, Set.of("PENDING"), "REJECTED")
                    .orElseThrow(() -> new BusinessException(400, "审核失败，请刷新后重试"));
            audit.append("TOPIC", topicId, operatorId, "REJECT", detail);
            notifications.publish(new ForumNotification(
                    topic.authorId(), ForumNotificationPort.TYPE_TOPIC_REJECTED, null, topicId,
                    Map.of("topicTitle", topic.title(), "reason", detail)));
        }
    }

    @Override
    @Transactional
    public void moderateTopic(long topicId, TopicModeration command, long operatorId) {
        TopicRecord topic = requireTopic(topicId);
        String pinnedScope = command.pinnedScope() == null ? null : command.pinnedScope().trim().toUpperCase(Locale.ROOT);
        if (pinnedScope != null && !PINNED_SCOPES.contains(pinnedScope)) {
            throw new BusinessException(400, "置顶范围无效");
        }
        if (pinnedScope == null && command.featured() == null && command.locked() == null) {
            throw new BusinessException(400, "没有需要变更的属性");
        }
        if (!topics.updateModerationFlags(topicId, pinnedScope, command.featured(), command.locked())) {
            throw new BusinessException(400, "帖子属性更新失败");
        }
        audit.append("TOPIC", topicId, operatorId, "MODERATE",
                describeModeration(pinnedScope, command.featured(), command.locked()));

        // 加精是对作者的正反馈：老站发积分也发通知，取消精华则不打扰
        if (Boolean.TRUE.equals(command.featured()) && !topic.featured()) {
            growth.fireTask(topic.authorId(), ForumGrowthPort.TASK_TOPIC_FEATURED);
            if (topic.authorId() != operatorId) {
                notifications.publish(new ForumNotification(
                        topic.authorId(), ForumNotificationPort.TYPE_TOPIC_FEATURED, operatorId, topicId,
                        Map.of("topicTitle", topic.title()),
                        ForumNotificationPort.TYPE_TOPIC_FEATURED + ":" + topicId));
            }
        }
    }

    @Override
    @Transactional
    public void takeDownTopic(long topicId, String reason, long operatorId) {
        TopicRecord topic = requireTopic(topicId);
        String detail = normalizeDetail(reason);
        if (detail.isEmpty()) {
            throw new BusinessException(400, "请填写下架退回原因");
        }
        topics.changeStatus(topicId, Set.of("PUBLISHED"), "REJECTED")
                .orElseThrow(() -> new BusinessException(400, "只有已发布的帖子可以下架退回"));
        audit.append("TOPIC", topicId, operatorId, "TAKE_DOWN", detail);
        notifications.publish(new ForumNotification(
                topic.authorId(), ForumNotificationPort.TYPE_TOPIC_REJECTED, operatorId, topicId,
                Map.of("topicTitle", topic.title(), "reason", detail)));
    }

    @Override
    @Transactional(readOnly = true)
    public void requireRevisableTopic(long topicId) {
        requireRevisableStatus(topics.findStatus(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在")));
    }

    private static void requireRevisableStatus(String status) {
        if ("DRAFT".equals(status) || "DELETED".equals(status)) {
            throw new BusinessException(400, "草稿与回收站中的帖子不支持后台修订");
        }
    }

    @Override
    @Transactional
    public void reviseTopic(long topicId, TopicRevision command, long operatorId) {
        TopicRecord topic = topics.findByIdForUpdate(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        requireRevisableStatus(topic.status());
        String note = normalizeDetail(command.note());
        if (note.isEmpty()) {
            throw new BusinessException(400, "请填写修订说明");
        }
        String title = command.title() == null ? "" : command.title().trim();
        if (title.length() < 2 || title.length() > 120) {
            throw new BusinessException(400, "标题长度需在 2-120 字之间");
        }
        String contentHtml = sanitizer.sanitize(command.content());
        if (sanitizer.toExcerpt(sanitizer.stripHiddenBlocks(contentHtml), 1).isEmpty()
                && sanitizer.toExcerpt(contentHtml, 1).isEmpty()) {
            throw new BusinessException(400, "内容不能为空");
        }
        if (contentHtml.length() > 300_000) {
            throw new BusinessException(400, "内容过长");
        }
        String coverImage = normalizeTopicCover(command.coverImage());
        Set<Long> added = new LinkedHashSet<>(sanitizer.siteImageIds(coverImage, contentHtml));
        if (!added.isEmpty()) {
            added.removeAll(sanitizer.siteImageIds(topic.coverImage(), topic.contentHtml()));
            if (!added.isEmpty()) revisionImages.requireNewImages(operatorId, added);
        }
        String viewAccess = normalizeEnum(command.viewAccess(), TOPIC_VIEW_ACCESS,
                topic.viewAccess() == null ? "PUBLIC" : topic.viewAccess(), "阅读权限设置无效");

        topics.updateContent(topicId, new TopicContentPatch(null, null, title, contentHtml, coverImage, viewAccess));

        if (command.topicName() != null || command.tagNames() != null) {
            List<Long> tagIds = resolveTopicLabels(operatorId, command.topicName(), command.tagNames());
            tags.unbindAllFromTopic(topicId);
            if (!tagIds.isEmpty()) {
                tags.bindToTopic(topicId, tagIds);
            }
        }
        audit.append("TOPIC", topicId, operatorId, "REVISE", note);
    }

    @Override
    @Transactional
    public void restoreTopic(long topicId, long operatorId) {
        requireTopic(topicId);
        topics.changeStatus(topicId, Set.of("REJECTED", "DELETED"), "PUBLISHED")
                .orElseThrow(() -> new BusinessException(400, "只有已下架或回收站中的帖子可以恢复"));
        audit.append("TOPIC", topicId, operatorId, "RESTORE", "");
    }

    @Override
    @Transactional
    public void deleteTopic(long topicId, String reason, long operatorId) {
        requireTopic(topicId);
        topics.changeStatus(topicId, ADMIN_DELETABLE, "DELETED")
                .orElseThrow(() -> new BusinessException(400, "删除失败，请刷新后重试"));
        audit.append("TOPIC", topicId, operatorId, "DELETE", normalizeDetail(reason));
    }

    // ---------- 回复 ----------

    @Override
    @Transactional(readOnly = true)
    public PageResult<ForumAdministrationView.ReplyItem> listReplies(
            String status, Long topicId, Long authorId, String keyword, int page, int size) {
        String normalizedStatus = normalizeReplyStatus(status);
        String normalizedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        int pageSize = clampSize(size);
        int pageIndex = Math.max(0, page - 1);

        long total = replies.countForAdmin(normalizedStatus, topicId, authorId, normalizedKeyword);
        List<AdminReplyRecord> rows = replies.pageForAdmin(
                normalizedStatus, topicId, authorId, normalizedKeyword, pageIndex * pageSize, pageSize);

        Map<Long, AuthorSummary> authorMap = replyAuthors(rows);
        List<ForumAdministrationView.ReplyItem> items = rows.stream()
                .map(row -> toReplyItem(row, authorMap))
                .toList();
        return pageResult(items, total, pageIndex, pageSize);
    }

    private Map<Long, AuthorSummary> replyAuthors(List<AdminReplyRecord> rows) {
        Set<Long> userIds = new LinkedHashSet<>();
        for (AdminReplyRecord row : rows) {
            userIds.add(row.authorId());
            if (row.parentAuthorId() != null) userIds.add(row.parentAuthorId());
            if (row.replyToUserId() != null) userIds.add(row.replyToUserId());
            if (row.deletedBy() != null) userIds.add(row.deletedBy());
        }
        return userIds.isEmpty() ? Map.of() : authors.findByIds(userIds);
    }

    @Override
    @Transactional
    public void highlightReply(long replyId, boolean highlighted, long operatorId) {
        var reply = replies.findPublishedById(replyId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        var topic = topics.findById(reply.topicId())
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        if (!replies.setHighlighted(replyId, highlighted)) {
            return;
        }
        audit.append("REPLY", replyId, operatorId, highlighted ? "HIGHLIGHT" : "UNHIGHLIGHT",
                "topic=" + topic.id());
        if (highlighted && reply.authorId() != operatorId) {
            notifications.publish(new ForumNotification(
                    reply.authorId(), ForumNotificationPort.TYPE_REPLY_HIGHLIGHTED, operatorId, topic.id(),
                    Map.of("topicTitle", topic.title()),
                    ForumNotificationPort.TYPE_REPLY_HIGHLIGHTED + ":" + replyId));
        }
    }

    @Override
    @Transactional
    public void deleteReply(long replyId, String reason, long operatorId) {
        var reply = replies.findPublishedById(replyId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        Long acceptedReplyId = topics.findByIdForUpdate(reply.topicId())
                .map(TopicRecord::acceptedReplyId).orElse(null);
        if (acceptedReplyId != null && acceptedReplyId == replyId) {
            throw new BusinessException(400, "已被采纳的回复不能删除");
        }
        replies.softDeleteWithChildren(replyId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        audit.append("REPLY", replyId, operatorId, "DELETE", normalizeDetail(reason));
    }

    // ---------- 组装与规整 ----------

    private TopicRecord requireTopic(long topicId) {
        return topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
    }

    private static ForumAdministrationView.Board toBoardView(AdminBoardRecord board) {
        return new ForumAdministrationView.Board(
                board.id(), board.slug(), board.name(), board.description(), board.icon(),
                board.sort(), board.status(), board.categoryId(), board.categoryName(),
                board.viewAccess(), board.postAccess(), board.topicCount(), board.replyCount(),
                board.followCount(), board.lastActiveAt());
    }

    private static ForumAdministrationView.TopicItem toTopicItem(TopicRecord topic, AuthorSummary author) {
        return new ForumAdministrationView.TopicItem(
                topic.id(), topic.title(), topic.coverImage(), topic.boardSlug(), topic.boardName(),
                topic.authorId(), author == null ? "用户" + topic.authorId() : author.displayName(),
                topic.type(), topic.status(), topic.pinnedScope(), topic.featured(), topic.locked(),
                topic.viewCount(), topic.replyCount(),
                topic.createdAt(), topic.lastReplyAt());
    }

    private ForumAdministrationView.ReplyItem toReplyItem(
            AdminReplyRecord row, Map<Long, AuthorSummary> authorMap) {
        AuthorSummary author = authorMap.get(row.authorId());
        String authorName = author == null ? "用户" + row.authorId() : author.displayName();
        String avatarUrl = author == null || author.avatarUrl() == null ? "" : author.avatarUrl();
        String parentAuthorName = row.parentAuthorId() == null
                ? null : resolveDisplayName(authorMap, row.parentAuthorId());
        String parentExcerpt = row.parentContentHtml() == null
                ? null : sanitizer.toExcerpt(row.parentContentHtml(), 120);
        boolean parentDeleted = row.parentReplyId() != null
                && (row.parentStatus() == null || !"PUBLISHED".equals(row.parentStatus()));
        String replyToAuthorName = row.replyToUserId() == null
                ? null : resolveDisplayName(authorMap, row.replyToUserId());
        String deletedByName = row.deletedBy() == null
                ? null : resolveDisplayName(authorMap, row.deletedBy());
        String contentText = sanitizer == null ? "" : sanitizer.toExcerpt(row.contentHtml(), 600);
        List<String> imageUrls = sanitizer == null ? List.of() : sanitizer.previewImages(row.contentHtml(), 4);
        return new ForumAdministrationView.ReplyItem(
                row.id(),
                row.topicId(),
                row.topicTitle(),
                row.boardSlug(),
                row.boardName(),
                row.authorId(),
                authorName,
                avatarUrl,
                row.parentReplyId(),
                row.floorNo(),
                row.parentFloorNo(),
                parentAuthorName,
                parentExcerpt == null || parentExcerpt.isBlank() || (parentDeleted && "PUBLISHED".equals(row.status()))
                        ? null : parentExcerpt,
                parentDeleted,
                replyToAuthorName,
                contentText,
                imageUrls,
                row.status(),
                row.reactionCount(),
                row.childCount(),
                row.highlighted(),
                row.accepted(),
                row.createdAt(),
                row.deletedBy(),
                deletedByName,
                row.deletedAt(),
                row.deleteReason()
        );
    }

    private static String resolveDisplayName(Map<Long, AuthorSummary> authorMap, long userId) {
        AuthorSummary summary = authorMap.get(userId);
        return summary == null ? "用户" + userId : summary.displayName();
    }

    private static String normalizeReplyStatus(String status) {
        if (status == null || status.isBlank()) {
            return "PUBLISHED";
        }
        return switch (status.trim().toUpperCase(Locale.ROOT)) {
            case "PUBLISHED", "VISIBLE" -> "PUBLISHED";
            case "DELETED" -> "DELETED";
            default -> throw new BusinessException(400, "无效的回复状态筛选");
        };
    }

    private static BoardUpsert normalizeBoard(BoardUpsert command, boolean creating) {
        String slug = command.slug() == null ? "" : command.slug().trim().toLowerCase(Locale.ROOT);
        if (creating && !slug.matches("^[a-z][a-z0-9-]{1,62}$")) {
            throw new BusinessException(400, "版块标识需为 2-63 位小写字母/数字/连字符，且以字母开头");
        }
        String name = command.name() == null ? "" : command.name().trim();
        if (name.isEmpty() || name.length() > 64) {
            throw new BusinessException(400, "版块名称需在 1-64 字之间");
        }
        String description = command.description() == null ? "" : command.description().trim();
        if (description.length() > 255) {
            throw new BusinessException(400, "版块简介最长 255 字");
        }
        String icon = command.icon() == null ? "" : command.icon().trim();
        if (icon.length() > 128) {
            throw new BusinessException(400, "版块图标最长 128 字符");
        }
        String status = command.status() == null || command.status().isBlank()
                ? "ACTIVE" : command.status().trim().toUpperCase(Locale.ROOT);
        if (!BOARD_STATUSES.contains(status)) {
            throw new BusinessException(400, "版块状态无效");
        }
        String viewAccess = normalizeEnum(command.viewAccess(), BOARD_VIEW_ACCESS, "PUBLIC", "版块阅读权限无效");
        String postAccess = normalizeEnum(command.postAccess(), BOARD_POST_ACCESS, "SIGNIN", "版块发帖权限无效");
        return new BoardUpsert(slug, name, description, icon, command.sort(), status,
                command.categoryId(), viewAccess, postAccess);
    }

    private static String normalizeEnum(String value, Set<String> allowed, String fallback, String message) {
        if (value == null || value.isBlank()) return fallback;
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) throw new BusinessException(400, message);
        return normalized;
    }

    private static ForumBoardPersistencePort.BoardUpsert toPersistence(BoardUpsert command) {
        return new ForumBoardPersistencePort.BoardUpsert(
                command.slug(), command.name(), command.description(), command.icon(),
                command.sort(), command.status(), command.categoryId(),
                command.viewAccess(), command.postAccess());
    }

    private static String normalizeTopicStatus(String status) {
        if (status == null || status.isBlank()) return null;
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!TOPIC_STATUSES.contains(normalized)) {
            throw new BusinessException(400, "无效的状态筛选");
        }
        return normalized;
    }

    private static String describeModeration(String pinnedScope, Boolean featured, Boolean locked) {
        StringBuilder detail = new StringBuilder();
        if (pinnedScope != null) detail.append("pinned=").append(pinnedScope).append(' ');
        if (featured != null) detail.append("featured=").append(featured).append(' ');
        if (locked != null) detail.append("locked=").append(locked);
        return detail.toString().trim();
    }

    private List<Long> resolveTopicLabels(long actorId, String topicName, List<String> tagNames) {
        List<Long> ids = new ArrayList<>();
        String topic = normalizeTopicLabel(topicName);
        if (topic != null) {
            ids.add(tags.upsert("TOPIC", topic, actorId));
        }
        Set<String> uniqueTags = new LinkedHashSet<>();
        if (tagNames != null) {
            for (String raw : tagNames) {
                String name = normalizeTopicLabel(raw);
                if (name != null) uniqueTags.add(name);
            }
        }
        if (uniqueTags.size() > MAX_TAGS) {
            throw new BusinessException(400, "标签最多 " + MAX_TAGS + " 个");
        }
        for (String name : uniqueTags) {
            ids.add(tags.upsert("TAG", name, actorId));
        }
        return ids;
    }

    private static String normalizeTopicLabel(String name) {
        if (name == null) return null;
        String normalized = name.trim();
        while (normalized.startsWith("#")) {
            normalized = normalized.substring(1).trim();
        }
        if (normalized.isEmpty()) return null;
        for (int i = 0; i < normalized.length(); i++) {
            if (Character.isISOControl(normalized.charAt(i))) {
                throw new BusinessException(400, "话题/标签包含无效控制字符");
            }
        }
        if (normalized.length() > 24) {
            throw new BusinessException(400, "话题/标签不能超过 24 字");
        }
        return normalized;
    }

    private static String normalizeTopicCover(String coverImage) {
        if (coverImage == null || coverImage.isBlank()) return "";
        String url = coverImage.trim();
        boolean validScheme = url.startsWith("https://")
                || url.startsWith("http://")
                || (url.startsWith("/") && !url.startsWith("//") && !url.contains("\\"));
        if (url.length() > 512 || !validScheme) {
            throw new BusinessException(400, "封面图片地址无效");
        }
        return url;
    }

    private static String normalizeDetail(String detail) {
        if (detail == null) return "";
        String normalized = detail.trim();
        if (normalized.length() > 500) {
            throw new BusinessException(400, "说明最长 500 字");
        }
        return normalized;
    }

    private static int clampSize(int size) {
        return PageSizePolicy.BACKOFFICE.resolve(size);
    }

    private static <T> PageResult<T> pageResult(List<T> items, long total, int pageIndex, int pageSize) {
        int totalPages = (int) Math.ceil(total / (double) pageSize);
        return new PageResult<>(items, total, totalPages, pageIndex, pageSize,
                pageIndex == 0, pageIndex >= totalPages - 1, items.isEmpty(), items.size());
    }
}
