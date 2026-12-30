package com.eypasoft.euframe.content.application.port.out;

public interface ContentMetricsReader {
    UserMetrics getUserMetrics(long userId);

    default UserMetrics getUserMetrics(long userId, boolean includeFavorites) {
        return getUserMetrics(userId);
    }

    record UserMetrics(
            long videoCount,
            long musicCount,
            long galleryCount,
            long gameCount,
            long literatureCount,
            long receivedLikeCount,
            long favoriteCount,
            long commentCount
    ) { }
}
