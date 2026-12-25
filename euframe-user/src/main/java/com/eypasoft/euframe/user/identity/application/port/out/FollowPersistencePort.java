package com.eypasoft.euframe.user.identity.application.port.out;

import java.util.List;

/** 关注关系的持久化出站端口。写操作都是幂等的：重复调用不报错，也不改变结果。 */
public interface FollowPersistencePort {

    /** followerId 关注的、账号仍正常（未封禁）的用户 id，按关注时间倒序，最多 limit 个。 */
    List<Long> findFollowedActiveAccountIds(long followerId, int limit);

    /**
     * 建立关注关系；已经关注时保持原样（关注时间不刷新）。只能关注正常账号：封禁与系统占位账号
     * 不接受新的关注（已有的关系留着，解封后照旧）。
     *
     * @return 调用结束后关系是否存在——目标不存在、不是正常账号且此前没关注时为 false
     */
    boolean follow(long followerId, long followingId);

    /**
     * 解除关注关系；本来就没关注时什么也不做。
     *
     * @return 是否真的删掉了一条关系
     */
    boolean unfollow(long followerId, long followingId);
}
