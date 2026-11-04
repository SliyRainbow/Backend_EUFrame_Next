package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.port.in.GetRelatedContentUseCase;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.NegativeFeedbackQuery;
import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 详情页的相关推荐：与查看者无关的部分按作品缓存（{@link RelatedContentCandidates}），
 * 取出后再按他本人去掉说过不感兴趣的作品与作者，最后按分级取卡片——缓存里的 id 只是候选，出卡时再过一次门禁。
 */
@Service
public class RelatedContentService implements GetRelatedContentUseCase {
    private final RelatedContentCandidates candidates;
    private final ListContentByIdsUseCase contentCards;
    private final ManagePrivacySettingUseCase privacy;
    private final NegativeFeedbackQuery feedback;

    public RelatedContentService(RelatedContentCandidates candidates,
                                 ListContentByIdsUseCase contentCards,
                                 ManagePrivacySettingUseCase privacy,
                                 NegativeFeedbackQuery feedback) {
        this.candidates = candidates;
        this.contentCards = contentCards;
        this.privacy = privacy;
        this.feedback = feedback;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentFeedView.Item> related(Long viewerId, long articleId, int size, ContentRating viewerRating) {
        int limit = Math.max(1, Math.min(size, MAX_SIZE));
        List<Long> ranked = candidates.rankedFor(articleId, viewerRating);
        if (ranked.isEmpty()) return List.of();

        // 关掉个性化的人不用他的任何个人数据，与游客看到的一样
        NegativeFeedback negative = viewerId != null && privacy.settingOf(viewerId).personalizedEnabled()
                ? feedback.feedbackOf(viewerId) : NegativeFeedback.NONE;
        List<Long> wanted = ranked.stream().filter(id -> !negative.dismissedArticleIds().contains(id)).toList();
        return contentCards.listVisible(wanted, viewerRating).stream()
                .filter(card -> card.authorId() == null || !negative.mutedAuthorIds().contains(Long.parseLong(card.authorId())))
                .limit(limit)
                .toList();
    }
}
