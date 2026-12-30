package com.eypasoft.euframe.user.api;

/**
 * Content statistics required by the user profile.
 * The user module owns this contract and the content module provides its implementation.
 */
public interface UserContentStatisticsProvider {
    UserContentStatistics getStatistics(Long userId);

    default UserContentStatistics getStatistics(Long userId, boolean includeFavorites) {
        return getStatistics(userId);
    }

    record UserContentStatistics(
            long contentCount, long videoCount, long musicCount, long galleryCount,
            long gameCount, long literatureCount, long postCount, long receivedLikeCount,
            long commentCount, long favoriteCount
    ) { }
}
