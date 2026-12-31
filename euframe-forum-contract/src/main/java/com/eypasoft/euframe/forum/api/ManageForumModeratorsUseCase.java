package com.eypasoft.euframe.forum.api;

import java.time.Instant;
import java.util.List;

/**
 * 版主任免。**只有全站管理员**能调用——任命权影响面超出单个版块，
 * 不给版主"自己发展下线"的能力（老站允许，我们刻意收紧）。
 *
 * 放在 forum-contract 里，因为调用方是 euframe-admin。
 */
public interface ManageForumModeratorsUseCase {
    List<ModeratorEntry> list(long boardId);
    /** 已经是版主时幂等返回 false。 */
    boolean grant(long boardId, long userId, long operatorId);
    boolean revoke(long boardId, long userId, long operatorId);

    /** 版主申请收件箱；status 为空取全部。 */
    List<ApplicationEntry> listApplications(String status);

    /** 按状态统计版主申请数量；status 为空统计全部。 */
    long countApplications(String status);

    /** 批准申请：授权 + 标记申请已处理。 */
    void approveApplication(long applicationId, long operatorId, String note);

    void rejectApplication(long applicationId, long operatorId, String note);

    record ApplicationEntry(
            String id,
            String boardId,
            String boardName,
            String userId,
            String displayName,
            String avatarUrl,
            String reason,
            String status,
            Instant createdAt
    ) { }

    record ModeratorEntry(
            String userId,
            String displayName,
            String avatarUrl,
            Instant grantedAt
    ) { }
}
