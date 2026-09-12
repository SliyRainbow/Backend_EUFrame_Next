package com.eypasoft.euframe.content.service;

import com.eypasoft.euframe.content.application.port.out.ContentMetricsReader;
import com.eypasoft.euframe.user.api.UserContentStatisticsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserContentStatisticsProviderAdapter implements UserContentStatisticsProvider {
    private final ContentMetricsReader metrics;

    public UserContentStatisticsProviderAdapter(ContentMetricsReader metrics) {
        this.metrics = metrics;
    }

    @Override
    @Transactional(readOnly = true)
    public UserContentStatistics getStatistics(Long userId) {
        ContentMetricsReader.UserMetrics values = metrics.getUserMetrics(userId);
        long contentCount = values.videoCount()
                + values.musicCount()
                + values.galleryCount()
                + values.gameCount()
                + values.literatureCount();
        return new UserContentStatistics(
                contentCount,
                values.videoCount(),
                values.musicCount(),
                values.galleryCount(),
                values.gameCount(),
                values.literatureCount(),
                0L,
                values.receivedLikeCount(),
                values.commentCount(),
                values.favoriteCount()
        );
    }
}
