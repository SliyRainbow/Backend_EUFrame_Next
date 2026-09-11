package com.eypasoft.euframe.forum.application.port.out;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface ForumBoardPersistencePort {
    List<BoardRecord> listActive();
    /** 管理端：全部版块（含 HIDDEN），status 一并返回。 */
    List<AdminBoardRecord> listAll();
    Optional<BoardRecord> findActiveBySlug(String slug);
    Optional<AdminBoardRecord> findAnyById(long boardId);
    /** slug 冲突时返回空。 */
    Optional<Long> insertBoard(BoardUpsert command);
    boolean updateBoard(long boardId, BoardUpsert command);

    /** 版块分类（老站 plate_cat）。 */
    List<CategoryRecord> listCategories();
    Optional<Long> insertCategory(String slug, String name, int sort);
    boolean updateCategory(long id, String name, int sort);
    /** 删除分类；其下版块的 category_id 置空（外键 ON DELETE SET NULL）。 */
    boolean deleteCategory(long id);
    Set<Long> findFollowedBoardIds(long userId, Collection<Long> boardIds);
    boolean isFollowing(long boardId, long userId);
    /** 返回操作后的关注数；版块不存在/停用时为空。 */
    Optional<FollowResult> addFollow(long boardId, long userId);
    Optional<FollowResult> removeFollow(long boardId, long userId);

    record BoardRecord(
            long id,
            String slug,
            String name,
            String description,
            String icon,
            Long categoryId,
            String categorySlug,
            String categoryName,
            String viewAccess,
            String postAccess,
            long topicCount,
            long replyCount,
            long followCount,
            Instant lastActiveAt
    ) { }

    record AdminBoardRecord(
            long id,
            String slug,
            String name,
            String description,
            String icon,
            int sort,
            String status,
            Long categoryId,
            String categorySlug,
            String categoryName,
            String viewAccess,
            String postAccess,
            long topicCount,
            long replyCount,
            long followCount,
            Instant lastActiveAt
    ) { }

    record FollowResult(boolean followed, long count) { }

    record CategoryRecord(long id, String slug, String name, int sort, long boardCount) { }

    /** 版块新建/编辑的字段集合；slug 只在新建时使用。 */
    record BoardUpsert(String slug, String name, String description, String icon, int sort, String status,
                       Long categoryId, String viewAccess, String postAccess) { }
}
