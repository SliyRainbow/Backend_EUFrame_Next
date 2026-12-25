package com.eypasoft.euframe.forum.api;

import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;

import com.eypasoft.euframe.common.model.PageResult;

/**
 * 论坛跨帖话题（{@code TOPIC}）与帖子微标签（{@code TAG}）管理端治理入站端口。
 *
 * <p>所有写操作同事务记录 {@code forum.moderation_event} 审计日志，并由关系库行级触发器自动登记
 * {@code system.search_index_dirty} 增量检索同步脏队列。</p>
 */
public interface ManageForumTagsUseCase {

    enum TagListFilter {
        TOPIC,
        TAG,
        UNUSED
    }

    PageResult<ForumAdministrationView.TagItem> listTags(TagListFilter filter, String keyword, int page, int size);

    ForumAdministrationView.TagItem createTag(String kind, String name, boolean pinned, long operatorId);

    ForumAdministrationView.TagItem renameTag(long tagId, String name, long operatorId);

    ForumAdministrationView.TagItem pinTag(long tagId, boolean pinned, long operatorId);

    ForumAdministrationView.TagMergeResult mergeTag(long sourceTagId, long targetTagId, long operatorId);

    void deleteTag(long tagId, long operatorId);

    ForumAdministrationView.TagPurgeResult purgeUnusedTags(long operatorId);
}
