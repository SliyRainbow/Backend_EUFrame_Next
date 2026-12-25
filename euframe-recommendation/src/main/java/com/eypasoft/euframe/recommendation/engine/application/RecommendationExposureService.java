package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecordRecommendationExposureUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationExposureStore;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashMap;

/** 验证实际曝光属于当前账号的有效推荐批次，按分区统计并更新近期曝光降权信号。 */
@Service
public class RecommendationExposureService implements RecordRecommendationExposureUseCase {
    private static final Logger log = LoggerFactory.getLogger(RecommendationExposureService.class);
    private final RecommendationSessionStore sessions;
    private final RecommendationExposureStore exposures;
    private final HomeFeedStatPort stats;
    private final ContentFeatureQuery content;
    private final ManagePrivacySettingUseCase privacy;
    private final BusinessClock clock;

    public RecommendationExposureService(RecommendationSessionStore sessions, RecommendationExposureStore exposures,
                                         HomeFeedStatPort stats, ContentFeatureQuery content,
                                         ManagePrivacySettingUseCase privacy, BusinessClock clock) {
        this.sessions = sessions;
        this.exposures = exposures;
        this.stats = stats;
        this.content = content;
        this.privacy = privacy;
        this.clock = clock;
    }

    @Override
    public void record(RecommendationViewer viewer, String batchId, ContentScope scope,
                       Collection<Long> articleIds, boolean clicked) {
        if (viewer.isGuest() || !privacy.settingOf(viewer.userId()).personalizedEnabled()) return;
        var session = sessions.findBatch(viewer.userId(), scope, batchId)
                .or(() -> sessions.find(viewer.userId(), scope))
                .filter(candidate -> candidate.batchId().equals(batchId)
                        && candidate.rating() == viewer.contentRating()
                        && candidate.scope().equals(scope))
                .orElse(null);
        if (session == null) return;
        Set<Long> requested = new HashSet<>(articleIds);
        var ranked = session.articles().stream().filter(article -> requested.contains(article.articleId())).toList();
        if (ranked.isEmpty()) return;
        Map<RecallChannel, Integer> impressions = new EnumMap<>(RecallChannel.class);
        Map<RecallChannel, Integer> clicks = new EnumMap<>(RecallChannel.class);
        Set<Long> visible = new HashSet<>();
        var day = clock.today();
        try {
            var allowed = content.features(ranked.stream().map(article -> article.articleId()).toList(), viewer.contentRating(), scope).keySet();
            Map<Long, RecallChannel> articles = new LinkedHashMap<>();
            for (var article : ranked) {
                if (!allowed.contains(article.articleId())) continue;
                articles.put(article.articleId(), article.reason().channel());
                visible.add(article.articleId());
            }
            for (var receipt : exposures.record(viewer.userId(), scope, day, articles, clicked).values()) {
                if (receipt.firstImpression()) impressions.merge(receipt.reason(), 1, Integer::sum);
                if (receipt.firstClick()) clicks.merge(receipt.reason(), 1, Integer::sum);
            }
            if (!visible.isEmpty()) sessions.markExposed(viewer.userId(), visible);
            stats.addObserved(day, scope.type() == null ? "HOME" : scope.type().name(), impressions, clicks);
        } catch (DataAccessException exception) {
            log.warn("Recording recommendation exposure failed; browsing remains available", exception);
        }
    }
}
