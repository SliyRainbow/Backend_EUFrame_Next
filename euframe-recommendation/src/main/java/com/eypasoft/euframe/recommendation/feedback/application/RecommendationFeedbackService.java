package com.eypasoft.euframe.recommendation.feedback.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.in.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.port.in.ContentTagQuery;
import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.application.query.ContentTagView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.ManageRecommendationFeedbackUseCase;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.NegativeFeedbackQuery;
import com.eypasoft.euframe.recommendation.feedback.application.port.out.RecommendationFeedbackPort;
import com.eypasoft.euframe.recommendation.feedback.application.port.out.RecommendationFeedbackPort.Entry;
import com.eypasoft.euframe.recommendation.feedback.application.query.RecommendationFeedbackView;
import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;
import com.eypasoft.euframe.recommendation.shared.application.port.out.RecommendationCachePort;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 不感兴趣的标记与恢复。
 *
 * <p>标签一律按规范标签处理：屏蔽时存规范标签；读的时候再换一次——他屏蔽的标签可能在那之后才被并成同义词，
 * 作品已改挂规范标签，不换就对不上。恢复同理，按规范标签匹配，屏蔽过的别名一并恢复。</p>
 */
@Service
public class RecommendationFeedbackService implements ManageRecommendationFeedbackUseCase, NegativeFeedbackQuery {
    private final RecommendationFeedbackPort feedback;
    private final ContentFeatureQuery contentFeatures;
    private final ListContentByIdsUseCase contentCards;
    private final ContentTagQuery contentTags;
    private final IdentityAccountDirectory accounts;
    private final RecommendationCachePort recommendations;
    private final BusinessClock clock;

    public RecommendationFeedbackService(RecommendationFeedbackPort feedback,
                                         ContentFeatureQuery contentFeatures,
                                         ListContentByIdsUseCase contentCards,
                                         ContentTagQuery contentTags,
                                         IdentityAccountDirectory accounts,
                                         RecommendationCachePort recommendations,
                                         BusinessClock clock) {
        this.feedback = feedback;
        this.contentFeatures = contentFeatures;
        this.contentCards = contentCards;
        this.contentTags = contentTags;
        this.accounts = accounts;
        this.recommendations = recommendations;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void dismissArticle(long userId, long articleId, ContentRating viewerRating) {
        if (contentFeatures.features(List.of(articleId), viewerRating).isEmpty()) {
            throw new BusinessException(404, "作品不存在");
        }
        feedback.dismissArticle(userId, articleId, clock.now());
        feedback.trimDismissedArticles(userId, MAX_DISMISSED_ARTICLES);
        recommendations.evict(userId);
    }

    @Override
    @Transactional
    public void restoreArticle(long userId, long articleId) {
        feedback.restoreArticle(userId, articleId);
        recommendations.evict(userId);
    }

    @Override
    @Transactional
    public int restoreAllArticles(long userId) {
        int restored = feedback.restoreAllArticles(userId);
        if (restored > 0) recommendations.evict(userId);
        return restored;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<RecommendationFeedbackView.DismissedArticle> dismissedArticles(
            long userId, int page, int size, ContentRating viewerRating) {
        PageResult<Entry> rows = feedback.findDismissedArticles(userId,
                new PageWindow(Math.max(0, page - 1), PageSizePolicy.PUBLIC.resolve(size)));
        Map<Long, ContentFeedView.Item> cards = new HashMap<>();
        contentCards.listVisible(rows.content().stream().map(Entry::id).toList(), viewerRating)
                .forEach(card -> cards.put(Long.parseLong(card.id()), card));
        List<RecommendationFeedbackView.DismissedArticle> visible = rows.content().stream()
                .filter(row -> cards.containsKey(row.id()))
                .map(row -> new RecommendationFeedbackView.DismissedArticle(row.at(), cards.get(row.id())))
                .toList();
        // 看不到的作品不展示但仍计入总数与分页：它们照样生效，翻页位置也不能因此错开
        return new PageResult<>(visible, rows.totalElements(), rows.totalPages(), rows.number(), rows.size(),
                rows.first(), rows.last(), visible.isEmpty(), visible.size());
    }

    @Override
    @Transactional
    public void muteAuthor(long userId, long authorId) {
        if (authorId == userId) throw new BusinessException(400, "不能屏蔽自己");
        if (!accounts.exists(authorId)) throw new BusinessException(404, "用户不存在");
        if (!feedback.isAuthorMuted(userId, authorId) && feedback.findMutedAuthors(userId).size() >= MAX_MUTED_AUTHORS) {
            throw new BusinessException(400, "不想看的创作者最多 " + MAX_MUTED_AUTHORS + " 位，请先恢复一些");
        }
        feedback.muteAuthor(userId, authorId, clock.now());
        recommendations.evict(userId);
    }

    @Override
    @Transactional
    public void unmuteAuthor(long userId, long authorId) {
        feedback.unmuteAuthor(userId, authorId);
        recommendations.evict(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RecommendationFeedbackView.MutedAuthor> mutedAuthors(long userId) {
        List<Entry> rows = feedback.findMutedAuthors(userId);
        if (rows.isEmpty()) return List.of();
        Map<Long, IdentityAccountView> profiles = accounts.findByIds(rows.stream().map(Entry::id).toList());
        return rows.stream()
                .filter(row -> profiles.containsKey(row.id()))
                .map(row -> {
                    IdentityAccountView profile = profiles.get(row.id());
                    return new RecommendationFeedbackView.MutedAuthor(row.id(), profile.displayName(), profile.avatar(), row.at());
                })
                .toList();
    }

    @Override
    @Transactional
    public void muteTag(long userId, long tagId) {
        ContentTagView.TagRef tag = contentTags.canonicalTags(List.of(tagId)).get(tagId);
        if (tag == null) throw new BusinessException(404, "标签不存在");
        List<Entry> muted = feedback.findMutedTags(userId);
        boolean already = canonicalIds(muted).containsKey(tag.id());
        if (!already && muted.size() >= MAX_MUTED_TAGS) {
            throw new BusinessException(400, "不想看的标签最多 " + MAX_MUTED_TAGS + " 个，请先恢复一些");
        }
        feedback.muteTag(userId, tag.id(), clock.now());
        recommendations.evict(userId);
    }

    @Override
    @Transactional
    public void unmuteTag(long userId, long tagId) {
        unmuteTags(userId, List.of(tagId));
    }

    @Override
    @Transactional
    public void unmuteTags(long userId, Collection<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) return;
        Set<Long> targets = new HashSet<>(tagIds);
        contentTags.canonicalTags(tagIds).values().forEach(tag -> targets.add(tag.id()));
        List<Entry> muted = feedback.findMutedTags(userId);
        Map<Long, ContentTagView.TagRef> canonical = contentTags.canonicalTags(muted.stream().map(Entry::id).toList());
        List<Long> restored = muted.stream().map(Entry::id)
                .filter(id -> targets.contains(id) || (canonical.containsKey(id) && targets.contains(canonical.get(id).id())))
                .toList();
        if (restored.isEmpty()) return;
        feedback.unmuteTags(userId, restored);
        recommendations.evict(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RecommendationFeedbackView.MutedTag> mutedTags(long userId) {
        List<Entry> rows = feedback.findMutedTags(userId);
        Map<Long, ContentTagView.TagRef> canonical = contentTags.canonicalTags(rows.stream().map(Entry::id).toList());
        // 两个屏蔽过的别名并到了同一个规范标签上：只列一次，时间取较新的那个（行已按时间倒序）
        Map<Long, RecommendationFeedbackView.MutedTag> byCanonical = new LinkedHashMap<>();
        for (Entry row : rows) {
            ContentTagView.TagRef tag = canonical.get(row.id());
            if (tag != null) byCanonical.putIfAbsent(tag.id(), new RecommendationFeedbackView.MutedTag(tag.id(), tag.name(), row.at()));
        }
        return List.copyOf(byCanonical.values());
    }

    @Override
    @Transactional(readOnly = true)
    public NegativeFeedback feedbackOf(long userId) {
        List<Entry> tags = feedback.findMutedTags(userId);
        return new NegativeFeedback(
                new HashSet<>(feedback.recentDismissedArticleIds(userId, MAX_DISMISSED_ARTICLES)),
                new HashSet<>(feedback.findMutedAuthors(userId).stream().map(Entry::id).toList()),
                canonicalIds(tags).keySet());
    }

    /** 这些屏蔽行对应的规范标签 id（键）→ 规范标签。 */
    private Map<Long, ContentTagView.TagRef> canonicalIds(List<Entry> rows) {
        if (rows.isEmpty()) return Map.of();
        Map<Long, ContentTagView.TagRef> byCanonical = new HashMap<>();
        contentTags.canonicalTags(rows.stream().map(Entry::id).toList()).values()
                .forEach(tag -> byCanonical.put(tag.id(), tag));
        return byCanonical;
    }
}
