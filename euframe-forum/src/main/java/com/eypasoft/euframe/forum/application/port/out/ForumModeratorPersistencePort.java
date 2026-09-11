package com.eypasoft.euframe.forum.application.port.out;

import java.time.Instant;
import java.util.List;

public interface ForumModeratorPersistencePort {
    boolean isModerator(long boardId, long userId);
    /** 该用户管理的版块 id；空表示不是任何版块的版主。 */
    List<Long> boardIdsOf(long userId);
    List<ModeratorRow> listByBoard(long boardId);
    /** 已存在则视为成功（幂等），返回是否新增。 */
    boolean grant(long boardId, long userId, long grantedBy);
    boolean revoke(long boardId, long userId);

    record ModeratorRow(long boardId, long userId, long grantedBy, Instant grantedAt) { }
}
