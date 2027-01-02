package com.eypasoft.euframe.forum.application.port.out;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface ForumTagPersistencePort {
    /** 不存在则创建（usage_count 从 0 起），返回 id；已存在直接复用。 */
    long upsert(String kind, String name, long createdBy);

    /** 批量创建或复用词条，返回与去重后输入顺序一致的 id 列表。 */
    default List<Long> upsertBatch(List<LabelInput> labels, long createdBy) {
        if (labels == null || labels.isEmpty()) return List.of();
        return labels.stream()
                .distinct()
                .map(label -> upsert(label.kind(), label.name(), createdBy))
                .toList();
    }

    /** 绑定帖子与标签并同步 usage_count；重复绑定为空操作。 */
    void bindToTopic(long topicId, Collection<Long> tagIds);

    /** 解绑帖子的全部话题/标签并回扣 usage_count（编辑重设标签用）。 */
    void unbindAllFromTopic(long topicId);

    Map<Long, List<LabelRecord>> listByTopicIds(Collection<Long> topicIds);

    long countForAdmin(AdminTagFilter filter, String keyword);

    List<AdminTagRecord> pageForAdmin(AdminTagFilter filter, String keyword, int offset, int limit);

    Optional<AdminTagRecord> findAdminById(long id);

    /** 按主键升序锁定指定词条，消除双词条合并并发死锁。 */
    Map<Long, LockedTagRecord> lockByIds(Collection<Long> ids);

    /** 严格新建词条；若同 kind 下同名已存在则返回空而不中止当前事务。 */
    Optional<Long> insertStrict(String kind, String name, boolean pinned, long createdBy);

    boolean existsByKindAndNameExcludingId(String kind, String name, long excludeId);

    void updateName(long id, String name);

    void updatePinned(long id, boolean pinned);

    /** 将源词条关联的全部帖子迁移至目标词条、精确重算目标 usage_count 并物理删除源词条，返回受影响帖子数。 */
    int mergeInto(long sourceId, long targetId);

    /** 解绑全部帖子关联并物理删除词条，返回解绑帖子数。 */
    int deleteWithBindings(long id);

    /** 批量物理清理所有未置顶且无任何帖子引用的空置话题与标签，返回清理条数。 */
    int purgeUnused();

    enum AdminTagFilter {
        TOPIC,
        TAG,
        UNUSED
    }

    record LabelInput(String kind, String name) { }

    record LabelRecord(long id, String kind, String name) { }

    record LockedTagRecord(long id, String kind, String name, boolean pinned, long usageCount, Instant createdAt) { }

    record AdminTagRecord(
            long id,
            String kind,
            String name,
            boolean pinned,
            long usageCount,
            long publishedCount,
            Instant createdAt
    ) { }
}
