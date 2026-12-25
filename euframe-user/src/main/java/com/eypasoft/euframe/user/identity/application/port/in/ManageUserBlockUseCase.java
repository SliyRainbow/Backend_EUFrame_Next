package com.eypasoft.euframe.user.identity.application.port.in;

import java.time.Instant;
import java.util.List;

/** 用户个人拉黑名单管理用例。 */
public interface ManageUserBlockUseCase {

    List<BlockedUserView> listBlocked(long blockerId);

    boolean isBlocked(long blockerId, long targetUserId);

    void block(long blockerId, long targetUserId);

    void unblock(long blockerId, long targetUserId);

    record BlockedUserView(
            long userId,
            String username,
            String nickname,
            String avatar,
            Instant blockedAt
    ) {
    }
}
