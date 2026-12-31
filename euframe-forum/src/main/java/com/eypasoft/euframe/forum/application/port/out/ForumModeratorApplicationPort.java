package com.eypasoft.euframe.forum.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 版主申请的读写（V27 forum.moderator_application）。 */
public interface ForumModeratorApplicationPort {

    /** 已有待处理申请时返回空（部分唯一索引保证）。 */
    Optional<Long> submit(long boardId, long userId, String reason);

    /** 我对这个版块是否已有待处理申请。 */
    boolean hasPending(long boardId, long userId);

    /** status 为空时取全部；按提交时间正序（先到先处理）。 */
    List<ApplicationRow> list(String status, int limit);

    /** status 为空时统计全部；按状态走 idx_forum_moderator_application_status 索引计数。 */
    long count(String status);

    Optional<ApplicationRow> findById(long id);

    /** 只有仍处于 PENDING 的申请能被处置，返回是否命中。 */
    boolean handle(long id, String status, long operatorId, String note);

    record ApplicationRow(
            long id,
            long boardId,
            String boardSlug,
            String boardName,
            long userId,
            String reason,
            String status,
            Long handledBy,
            Instant handledAt,
            String handledNote,
            Instant createdAt
    ) { }
}
