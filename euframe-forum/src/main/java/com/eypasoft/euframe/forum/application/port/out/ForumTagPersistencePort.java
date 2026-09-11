package com.eypasoft.euframe.forum.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface ForumTagPersistencePort {
    /** 不存在则创建（usage_count 从 0 起），返回 id；已存在直接复用。 */
    long upsert(String kind, String name, long createdBy);
    /** 绑定帖子与标签并同步 usage_count；重复绑定为空操作。 */
    void bindToTopic(long topicId, Collection<Long> tagIds);
    /** 解绑帖子的全部话题/标签并回扣 usage_count（编辑重设标签用）。 */
    void unbindAllFromTopic(long topicId);
    Map<Long, List<LabelRecord>> listByTopicIds(Collection<Long> topicIds);

    record LabelRecord(long id, String kind, String name) { }
}
