package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.forum.api.ManageForumTagsUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.AdminTagFilter;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.AdminTagRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.LockedTagRecord;
import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 论坛话题（{@code TOPIC}）与帖子微标签（{@code TAG}）管理端治理应用服务。
 *
 * <p>并发与一致性契约：双词条合并严格通过 {@link ForumTagPersistencePort#lockByIds} 按主键升序加行锁，
 * 杜绝并发互并死锁；所有写操作同事务落盘 {@code forum.moderation_event} 审计日志。</p>
 */
@Service
public class ForumTagAdministrationService implements ManageForumTagsUseCase {
    private static final int MAX_NAME_LENGTH = 24;

    private final ForumTagPersistencePort tags;
    private final ForumModerationAuditPort audit;

    public ForumTagAdministrationService(ForumTagPersistencePort tags, ForumModerationAuditPort audit) {
        this.tags = tags;
        this.audit = audit;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ForumAdministrationView.TagItem> listTags(
            TagListFilter filter, String keyword, int page, int size
    ) {
        AdminTagFilter effectiveFilter = toPersistenceFilter(filter);
        String trimmedKeyword = trimKeyword(keyword);
        int pageSize = PageSizePolicy.BACKOFFICE.resolve(size);
        int pageIndex = Math.max(0, page - 1);
        long total = tags.countForAdmin(effectiveFilter, trimmedKeyword);
        List<ForumAdministrationView.TagItem> items = tags.pageForAdmin(
                        effectiveFilter, trimmedKeyword, pageIndex * pageSize, pageSize)
                .stream()
                .map(ForumTagAdministrationService::toView)
                .toList();
        int totalPages = total == 0 ? 0 : (int) Math.ceil(total / (double) pageSize);
        return new PageResult<>(
                items, total, totalPages, pageIndex, pageSize,
                pageIndex == 0, totalPages == 0 || pageIndex >= totalPages - 1, items.isEmpty(), items.size()
        );
    }

    @Override
    @Transactional
    public ForumAdministrationView.TagItem createTag(String kind, String name, boolean pinned, long operatorId) {
        String normalizedKind = normalizeKind(kind);
        String normalizedName = validateLabelName(name);
        if (pinned && !"TOPIC".equals(normalizedKind)) {
            throw new BusinessException(400, "仅 #话题 支持设为置顶推荐");
        }
        long id = tags.insertStrict(normalizedKind, normalizedName, pinned, operatorId)
                .orElseThrow(() -> new BusinessException(409,
                        "TOPIC".equals(normalizedKind) ? "同名 #话题 已存在" : "同名帖子标签已存在"));
        audit.append("TAG", id, operatorId, "CREATE",
                normalizedKind + " " + normalizedName + (pinned ? " pinned=true" : ""));
        return requireTagView(id);
    }

    @Override
    @Transactional
    public ForumAdministrationView.TagItem renameTag(long tagId, String name, long operatorId) {
        String normalizedName = validateLabelName(name);
        LockedTagRecord existing = requireLocked(tagId);
        if (existing.name().equals(normalizedName)) {
            return requireTagView(tagId);
        }
        if (tags.existsByKindAndNameExcludingId(existing.kind(), normalizedName, tagId)) {
            throw new BusinessException(409, "同名话题或标签已存在，请使用「合并」将其归并");
        }
        tags.updateName(tagId, normalizedName);
        audit.append("TAG", tagId, operatorId, "RENAME",
                existing.kind() + " " + existing.name() + " -> " + normalizedName);
        return requireTagView(tagId);
    }

    @Override
    @Transactional
    public ForumAdministrationView.TagItem pinTag(long tagId, boolean pinned, long operatorId) {
        LockedTagRecord existing = requireLocked(tagId);
        if (!"TOPIC".equals(existing.kind())) {
            throw new BusinessException(400, "仅 #话题 支持设为置顶推荐");
        }
        if (existing.pinned() != pinned) {
            tags.updatePinned(tagId, pinned);
            audit.append("TAG", tagId, operatorId, pinned ? "PIN" : "UNPIN", existing.name());
        }
        return requireTagView(tagId);
    }

    @Override
    @Transactional
    public ForumAdministrationView.TagMergeResult mergeTag(long sourceTagId, long targetTagId, long operatorId) {
        if (sourceTagId == targetTagId) {
            throw new BusinessException(400, "不能将词条合并到它自己");
        }
        Map<Long, LockedTagRecord> locked = tags.lockByIds(List.of(sourceTagId, targetTagId));
        LockedTagRecord source = locked.get(sourceTagId);
        LockedTagRecord target = locked.get(targetTagId);
        if (source == null || target == null) {
            throw new BusinessException(404, "话题或标签不存在");
        }
        if (!source.kind().equals(target.kind())) {
            throw new BusinessException(400, "#话题 与帖子标签属于不同维度，不能跨类合并");
        }
        int affectedTopics = tags.mergeInto(sourceTagId, targetTagId);
        audit.append("TAG", targetTagId, operatorId, "MERGE",
                source.kind() + " " + source.name() + "(#" + source.id() + ") -> "
                        + target.name() + " topics=" + affectedTopics);
        return new ForumAdministrationView.TagMergeResult(
                source.id(), source.name(), requireTagView(targetTagId), affectedTopics);
    }

    @Override
    @Transactional
    public void deleteTag(long tagId, long operatorId) {
        LockedTagRecord existing = requireLocked(tagId);
        int detached = tags.deleteWithBindings(tagId);
        audit.append("TAG", tagId, operatorId, "DELETE",
                existing.kind() + " " + existing.name() + " detached=" + detached);
    }

    @Override
    @Transactional
    public ForumAdministrationView.TagPurgeResult purgeUnusedTags(long operatorId) {
        int deletedCount = tags.purgeUnused();
        if (deletedCount > 0) {
            audit.append("TAG", 0L, operatorId, "PURGE_UNUSED", "deleted=" + deletedCount);
        }
        return new ForumAdministrationView.TagPurgeResult(deletedCount);
    }

    private LockedTagRecord requireLocked(long tagId) {
        LockedTagRecord existing = tags.lockByIds(List.of(tagId)).get(tagId);
        if (existing == null) throw new BusinessException(404, "话题或标签不存在");
        return existing;
    }

    private ForumAdministrationView.TagItem requireTagView(long tagId) {
        return tags.findAdminById(tagId)
                .map(ForumTagAdministrationService::toView)
                .orElseThrow(() -> new BusinessException(404, "话题或标签不存在"));
    }

    private static ForumAdministrationView.TagItem toView(AdminTagRecord record) {
        return new ForumAdministrationView.TagItem(
                record.id(),
                record.kind(),
                record.name(),
                record.pinned(),
                record.usageCount(),
                record.publishedCount(),
                record.createdAt()
        );
    }

    private static AdminTagFilter toPersistenceFilter(TagListFilter filter) {
        if (filter == null) return AdminTagFilter.TOPIC;
        return switch (filter) {
            case TOPIC -> AdminTagFilter.TOPIC;
            case TAG -> AdminTagFilter.TAG;
            case UNUSED -> AdminTagFilter.UNUSED;
        };
    }

    private static String normalizeKind(String raw) {
        if (raw == null || raw.isBlank()) return "TOPIC";
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!"TOPIC".equals(upper) && !"TAG".equals(upper)) {
            throw new BusinessException(400, "词条类型仅支持 TOPIC 或 TAG");
        }
        return upper;
    }

    private static String validateLabelName(String raw) {
        if (raw == null) throw new BusinessException(400, "请输入名称");
        String cleaned = raw.trim();
        while (cleaned.startsWith("#")) {
            cleaned = cleaned.substring(1).trim();
        }
        if (cleaned.isEmpty()) {
            throw new BusinessException(400, "请输入名称");
        }
        if (cleaned.length() > MAX_NAME_LENGTH) {
            throw new BusinessException(400, "话题/标签名称不能超过 " + MAX_NAME_LENGTH + " 字");
        }
        if (cleaned.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessException(400, "名称包含非法控制字符");
        }
        return cleaned;
    }

    private static String trimKeyword(String keyword) {
        if (keyword == null) return "";
        String cleaned = keyword.trim();
        while (cleaned.startsWith("#")) {
            cleaned = cleaned.substring(1).trim();
        }
        return cleaned.length() > MAX_NAME_LENGTH ? cleaned.substring(0, MAX_NAME_LENGTH) : cleaned;
    }
}
