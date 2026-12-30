package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.out.ContentMetricsReader;
import com.eypasoft.euframe.user.api.UserContentStatisticsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 面向用户公开主页与账号中心的已发布内容及互动统计查询服务。
 *
 * <p>归属于内容模块的应用查询层（{@code application.query}），通过出站端口 {@link ContentMetricsReader}
 * 汇总视频、音乐、图集、游戏、文学五大分区的公开统计指标。</p>
 */
@Service
public class UserContentStatisticsQueryService implements UserContentStatisticsProvider {

    private final ContentMetricsReader metrics;

    public UserContentStatisticsQueryService(ContentMetricsReader metrics) {
        this.metrics = metrics;
    }

    @Override
    @Transactional(readOnly = true)
    public UserContentStatistics getStatistics(Long userId) {
        return getStatistics(userId, true);
    }

    @Override
    @Transactional(readOnly = true)
    public UserContentStatistics getStatistics(Long userId, boolean includeFavorites) {
        ContentMetricsReader.UserMetrics values = metrics.getUserMetrics(userId, includeFavorites);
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
