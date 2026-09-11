package com.eypasoft.euframe.user.api;

/**
 * 个人主页需要的论坛统计。用户域持有契约，论坛域提供实现
 * （与 UserContentStatisticsProvider 同一模式）。
 */
public interface UserForumStatisticsProvider {
    /** 该用户已发布（PUBLISHED）的帖子数。 */
    long publishedTopicCount(Long userId);
}
