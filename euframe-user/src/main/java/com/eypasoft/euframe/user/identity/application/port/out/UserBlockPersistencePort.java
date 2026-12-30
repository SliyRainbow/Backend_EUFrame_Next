package com.eypasoft.euframe.user.identity.application.port.out;

import com.eypasoft.euframe.user.identity.application.port.in.ManageUserBlockUseCase.BlockedUserView;

import java.util.List;

/** 用户拉黑关系持久化出站端口。 */
public interface UserBlockPersistencePort {

    List<BlockedUserView> listBlocked(long blockerId);

    boolean exists(long blockerId, long targetUserId);

    boolean existsBetween(long userIdA, long userIdB);

    List<Long> findBlockedUserIds(long blockerId, int limit);

    void insert(long blockerId, long targetUserId);

    void delete(long blockerId, long targetUserId);
}
