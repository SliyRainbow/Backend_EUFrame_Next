package com.eypasoft.euframe.recommendation.engine.application.port.out;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/**
 * 推荐会话，与近期的曝光、点击。都是可丢的派生数据（带 TTL），丢了就重排一份、少记几次指标，所以放缓存不落库。
 * 每人只保留最近一次会话：换一换就换成新的一份。
 */
public interface RecommendationSessionStore {

    default Optional<RecommendationSession> find(long userId) {
        return find(userId, ContentScope.ALL);
    }

    Optional<RecommendationSession> find(long userId, ContentScope scope);

    void save(long userId, RecommendationSession session);

    /** 近几天给他看过的作品（排序时降权，免得一刷新又是这几部）。 */
    Set<Long> recentlyExposed(long userId);

    /**
     * 记下这批给他看过了。
     *
     * @return 其中近几天里第一次给他看的那些：线上指标的曝光按人去重，数的就是它们
     */
    Set<Long> markExposed(long userId, Collection<Long> articleIds);

    /**
     * 记下他点开了这部。
     *
     * @return 这部近几天给他看过、而且还没点过时为 true：线上指标的点击按人去重，
     *         没给他看过的不算（免得拿任意作品 id 刷点击）
     */
    boolean markClicked(long userId, long articleId);
}
