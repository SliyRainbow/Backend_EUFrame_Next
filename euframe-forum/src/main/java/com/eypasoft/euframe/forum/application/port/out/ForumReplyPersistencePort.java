package com.eypasoft.euframe.forum.application.port.out;

import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplySort;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface ForumReplyPersistencePort {
    /**
     * 主楼列表：OLDEST/NEWEST 按 id（即楼层序）keyset 翻页；HOT 按 (reaction_count, id) 倒序
     * keyset 翻页（cursorId 仍是上一页最后一条的 id）。authorId 非空时只取该作者的主楼。
     */
    List<ReplyRecord> listFloors(long topicId, Long cursorId, int limit, ReplySort sort, Long authorId);
    default List<ReplyRecord> listFloors(
            long topicId, Long cursorId, int limit, ReplySort sort, Long authorId, Set<Long> excludedAuthorIds
    ) {
        return listFloors(topicId, cursorId, limit, sort, authorId);
    }
    /** 每个主楼最多取 limitPerParent 条楼中楼（楼层顺序）；0 表示不限。 */
    List<ReplyRecord> listChildren(Collection<Long> parentReplyIds, int limitPerParent);
    default List<ReplyRecord> listChildren(
            Collection<Long> parentReplyIds, int limitPerParent, Set<Long> excludedAuthorIds
    ) {
        return listChildren(parentReplyIds, limitPerParent);
    }

    /** 各主楼的楼中楼总数，用于"展开全部 N 条"。 */
    Map<Long, Long> countChildren(Collection<Long> parentReplyIds);
    default Map<Long, Long> countChildren(Collection<Long> parentReplyIds, Set<Long> excludedAuthorIds) {
        return countChildren(parentReplyIds);
    }

    /** 单个主楼的楼中楼分页（cursorId 之后的下一批）。 */
    List<ReplyRecord> listChildrenPage(long parentReplyId, Long cursorId, int limit);
    default List<ReplyRecord> listChildrenPage(
            long parentReplyId, Long cursorId, int limit, Set<Long> excludedAuthorIds
    ) {
        return listChildrenPage(parentReplyId, cursorId, limit);
    }
    Optional<ReplyRecord> findPublishedById(long replyId);
    /** 不过滤状态；管理端查看已删/已隐藏的被举报回复用。 */
    Optional<ReplyRecord> findAnyById(long replyId);
    /** "回复后可见"判定：该用户在此帖是否有已发布回复。 */
    boolean hasUserReplied(long topicId, long userId);
    /** viewer 在这些回复里点过赞的 id 集合。 */
    java.util.Set<Long> findReactedReplyIds(long userId, Collection<Long> replyIds);
    boolean hasReplyReaction(long replyId, long userId);
    /** 返回操作后的点赞数；回复不可见时为空。 */
    Optional<Long> addReplyReaction(long replyId, long userId);
    Optional<Long> removeReplyReaction(long replyId, long userId);
    /** 主楼原子取号并同步 topic/board 计数；帖子不可回复（锁定/隐藏）时返回空。 */
    Optional<ReplyRecord> insertFloor(long topicId, long authorId, String contentHtml);
    Optional<ReplyRecord> insertChild(long topicId, long parentReplyId, long authorId,
                                      Long replyToUserId, String contentHtml);
    /**
     * 软删回复：主楼级联其已发布楼中楼，帖子与版块 reply_count 同事务扣减。
     * 返回被删条数（含级联）；回复不存在或已删时为空。
     */
    Optional<Integer> softDeleteWithChildren(long replyId);

    /** 更新已发布回复的正文并写入 edited_at；回复不存在或非 PUBLISHED 状态时为空。 */
    default Optional<ReplyRecord> updateContent(long topicId, long replyId, String contentHtml) {
        throw new UnsupportedOperationException("updateContent is not implemented");
    }

    /** 本帖被标为精彩的回复，按楼层顺序，最多 limit 条。 */
    List<ReplyRecord> listHighlighted(long topicId, int limit);
    default List<ReplyRecord> listHighlighted(long topicId, int limit, Set<Long> excludedAuthorIds) {
        return listHighlighted(topicId, limit);
    }

    /** 设置/取消精彩标记，返回是否真的改动过。 */
    boolean setHighlighted(long replyId, boolean highlighted);

    /** 管理端跨帖回帖分页巡检（按创建时间倒序）。 */
    List<AdminReplyRecord> pageForAdmin(String status, Long topicId, Long authorId, String keyword,
                                        int offset, int limit);

    /** 管理端回帖筛选总条数。 */
    long countForAdmin(String status, Long topicId, Long authorId, String keyword);

    record ReplyRecord(
            long id,
            long topicId,
            long authorId,
            Long parentReplyId,
            Long replyToUserId,
            Integer floorNo,
            String contentHtml,
            long reactionCount,
            /** 版主标记的精彩回复 */
            boolean highlighted,
            Instant createdAt,
            /** 作者没被封禁（AccountStandingSql 判定）；封禁作者的楼层照留，内容只有版主和管理员看得到 */
            boolean authorInGoodStanding,
            Instant editedAt
    ) {
        public ReplyRecord(
                long id,
                long topicId,
                long authorId,
                Long parentReplyId,
                Long replyToUserId,
                Integer floorNo,
                String contentHtml,
                long reactionCount,
                boolean highlighted,
                Instant createdAt,
                boolean authorInGoodStanding
        ) {
            this(id, topicId, authorId, parentReplyId, replyToUserId, floorNo, contentHtml, reactionCount,
                    highlighted, createdAt, authorInGoodStanding, null);
        }
    }

    record AdminReplyRecord(
            long id,
            long topicId,
            String topicTitle,
            String boardSlug,
            String boardName,
            long authorId,
            Long parentReplyId,
            Integer floorNo,
            Integer parentFloorNo,
            Long parentAuthorId,
            String parentContentHtml,
            String parentStatus,
            Long replyToUserId,
            String contentHtml,
            String status,
            long reactionCount,
            long childCount,
            boolean highlighted,
            boolean accepted,
            Instant createdAt,
            Long deletedBy,
            Instant deletedAt,
            String deleteReason
    ) { }
}
