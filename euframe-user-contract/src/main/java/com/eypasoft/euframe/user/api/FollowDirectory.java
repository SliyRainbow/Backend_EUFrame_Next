package com.eypasoft.euframe.user.api;

import java.util.List;

/**
 * 关注关系的只读边界，供关注动态等跨模块读取。
 *
 * <p>只返回仍处于正常状态的账号：被封禁的人不再出现在任何人的关注动态里，
 * 调用方不必、也不应该再自己按账号状态过滤一遍。</p>
 */
public interface FollowDirectory {

    /** followerId 关注的账号 id，最近关注的在前，最多 limit 个。 */
    List<Long> followedAccountIds(long followerId, int limit);
}
