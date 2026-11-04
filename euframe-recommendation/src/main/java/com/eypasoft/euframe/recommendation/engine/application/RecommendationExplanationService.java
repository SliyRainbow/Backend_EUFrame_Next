package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.in.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.port.in.ContentTagQuery;
import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.application.query.ContentTagView;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.port.in.ExplainRecommendationsUseCase;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationExplanationView;
import com.eypasoft.euframe.recommendation.engine.domain.InterestProfile;
import com.eypasoft.euframe.recommendation.engine.domain.InterestProfileBuilder;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 画像与排推荐时同一口径（同一个 {@link InterestProfileBuilder}、同样只用当前分级下看得到的作品），
 * 他在管理页看到的兴趣就是真正影响推荐的那些。
 *
 * <p>关掉个性化推荐的人不推断兴趣：他选择了「不针对个人特征」，连给他本人看的画像也不算。</p>
 */
@Service
public class RecommendationExplanationService implements ExplainRecommendationsUseCase {
    static final int MAX_FEEDBACK_TAGS = 3;

    private final SignalCollector signals;
    private final ContentFeatureQuery contentFeatures;
    private final ListContentByIdsUseCase contentCards;
    private final ContentTagQuery contentTags;
    private final ManagePrivacySettingUseCase privacy;
    private final BusinessClock clock;
    private final InterestProfileBuilder profiles = new InterestProfileBuilder();

    public RecommendationExplanationService(SignalCollector signals,
                                            ContentFeatureQuery contentFeatures,
                                            ListContentByIdsUseCase contentCards,
                                            ContentTagQuery contentTags,
                                            ManagePrivacySettingUseCase privacy,
                                            BusinessClock clock) {
        this.signals = signals;
        this.contentFeatures = contentFeatures;
        this.contentCards = contentCards;
        this.contentTags = contentTags;
        this.privacy = privacy;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public RecommendationExplanationView.InterestProfile interestProfile(long userId, ContentRating viewerRating) {
        if (!privacy.settingOf(userId).personalizedEnabled()) {
            return new RecommendationExplanationView.InterestProfile(false, List.of());
        }
        UserSignals collected = signals.collect(userId);
        Map<Long, ContentFeatures> engaged = contentFeatures.features(collected.touchedArticleIds(), viewerRating);
        TagStatistics statistics = contentFeatures.tagStatistics();
        Instant now = clock.now();
        InterestProfile profile = profiles.build(collected, engaged, statistics, now);
        // 同一份输入去掉他选的兴趣再算一遍：哪些标签是从行为推出来的
        Set<Long> inferred = profiles.build(collected.withoutDeclaredInterests(), engaged, statistics, now).tagWeights().keySet();

        Map<Long, Double> weights = profile.tagWeights();
        double strongest = weights.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        if (strongest <= 0) return new RecommendationExplanationView.InterestProfile(true, List.of());
        Map<Long, ContentTagView.TagRef> names = contentTags.canonicalTags(weights.keySet());
        List<RecommendationExplanationView.InterestTag> tags = weights.entrySet().stream()
                .filter(entry -> names.containsKey(entry.getKey()))
                .sorted(Map.Entry.<Long, Double>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(entry -> new RecommendationExplanationView.InterestTag(
                        entry.getKey(), names.get(entry.getKey()).name(),
                        Math.round(entry.getValue() / strongest * 100) / 100.0,
                        collected.declaredTagIds().contains(entry.getKey()),
                        inferred.contains(entry.getKey())))
                .toList();
        return new RecommendationExplanationView.InterestProfile(true, tags);
    }

    @Override
    @Transactional(readOnly = true)
    public RecommendationExplanationView.FeedbackTargets feedbackTargets(long userId, long articleId,
                                                                         ContentRating viewerRating) {
        List<ContentFeedView.Item> cards = contentCards.listVisible(List.of(articleId), viewerRating);
        ContentFeatures work = contentFeatures.features(List.of(articleId), viewerRating).get(articleId);
        if (cards.isEmpty() || work == null) throw new BusinessException(404, "作品不存在");

        RecommendationExplanationView.Author author = work.authorId() == userId ? null
                : new RecommendationExplanationView.Author(work.authorId(), displayName(cards.getFirst()));
        List<ContentTagView.TagRef> tags = List.of();
        if (privacy.settingOf(userId).personalizedEnabled()) {
            UserSignals collected = signals.collect(userId);
            Map<Long, Double> interests = profiles.build(collected,
                    contentFeatures.features(collected.touchedArticleIds(), viewerRating),
                    contentFeatures.tagStatistics(), clock.now()).tagWeights();
            List<Long> matched = work.tagIds().stream()
                    .filter(interests::containsKey)
                    .sorted(Comparator.comparing(interests::get, Comparator.reverseOrder()))
                    .limit(MAX_FEEDBACK_TAGS)
                    .toList();
            Map<Long, ContentTagView.TagRef> names = contentTags.canonicalTags(matched);
            tags = matched.stream().map(names::get).filter(Objects::nonNull).toList();
        }
        return new RecommendationExplanationView.FeedbackTargets(articleId, author, tags);
    }

    private static String displayName(ContentFeedView.Item card) {
        String name = card.author() == null ? null : card.author().displayName();
        return name == null || name.isBlank() ? "作者" : name;
    }
}
