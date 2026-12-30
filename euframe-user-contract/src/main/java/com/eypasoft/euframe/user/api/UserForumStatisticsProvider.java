package com.eypasoft.euframe.user.api;

/**
 * 个人主页需要的论坛统计。用户域持有契约，论坛域提供实现
 * （与 UserContentStatisticsProvider 同一模式）。
 */
public interface UserForumStatisticsProvider {
    /** 该用户已发布（PUBLISHED）的帖子数。 */
    long publishedTopicCount(Long userId);

    /** 该用户收藏的帖子数；已删除/隐藏的帖子不计入——收藏者看不到的东西不该出现在他的收藏数里。 */
    long favoriteTopicCount(Long userId);

    default UserForumStatistics getStatistics(Long userId, boolean includeFavorites) {
        long published = publishedTopicCount(userId);
        long favorites = includeFavorites ? favoriteTopicCount(userId) : 0L;
        return new UserForumStatistics(published, favorites);
    }

    record UserForumStatistics(long publishedTopicCount, long favoriteTopicCount) { }
}
