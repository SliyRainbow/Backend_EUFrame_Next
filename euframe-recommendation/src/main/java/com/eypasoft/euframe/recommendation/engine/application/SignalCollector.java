package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.collection.application.port.in.CollectedArticleQuery;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.EngagementKind;
import com.eypasoft.euframe.recommendation.engine.domain.Interaction;
import com.eypasoft.euframe.recommendation.engine.domain.InteractionKind;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.NegativeFeedbackQuery;
import com.eypasoft.euframe.recommendation.history.application.port.in.RecentViewsQuery;
import com.eypasoft.euframe.recommendation.interest.application.port.in.DeclaredInterestQuery;
import com.eypasoft.euframe.user.api.FollowDirectory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * 把一个人散在各处的信号收拢成 {@link UserSignals}：浏览（本模块）、点赞与评论（互动模块）、
 * 收藏（收藏模块）、关注（用户模块），以及他在推荐里的表态——选的兴趣、说过的不感兴趣（本模块）。
 * 行为每类只取最近的一段：兴趣会变，太久以前的衰减后本来也没多少分量。
 */
@Component
public class SignalCollector {
    static final int VIEW_LIMIT = 200;
    static final int ENGAGEMENT_LIMIT = 300;
    static final int COLLECTION_LIMIT = 200;
    static final int FOLLOW_LIMIT = 500;

    private final RecentViewsQuery views;
    private final ArticleEngagementQuery engagements;
    private final CollectedArticleQuery collections;
    private final FollowDirectory follows;
    private final DeclaredInterestQuery declaredInterests;
    private final NegativeFeedbackQuery feedback;

    public SignalCollector(RecentViewsQuery views, ArticleEngagementQuery engagements,
                           CollectedArticleQuery collections, FollowDirectory follows,
                           DeclaredInterestQuery declaredInterests, NegativeFeedbackQuery feedback) {
        this.views = views;
        this.engagements = engagements;
        this.collections = collections;
        this.follows = follows;
        this.declaredInterests = declaredInterests;
        this.feedback = feedback;
    }

    public UserSignals collect(long userId) {
        List<Interaction> interactions = new ArrayList<>();
        views.recentViews(userId, VIEW_LIMIT).forEach(view -> interactions.add(
                new Interaction(view.articleId(), InteractionKind.VIEW, view.lastViewedAt(), view.viewDays())));
        engagements.recentEngagements(userId, ENGAGEMENT_LIMIT).forEach(engagement -> interactions.add(
                Interaction.of(engagement.articleId(),
                        engagement.kind() == EngagementKind.LIKE ? InteractionKind.LIKE : InteractionKind.COMMENT,
                        engagement.at())));
        collections.recentlyCollected(userId, COLLECTION_LIMIT).forEach(collected -> interactions.add(
                Interaction.of(collected.articleId(), InteractionKind.FAVORITE, collected.collectedAt())));
        return new UserSignals(userId, interactions, new HashSet<>(follows.followedAccountIds(userId, FOLLOW_LIMIT)),
                declaredInterests.declaredTagIds(userId), feedback.feedbackOf(userId));
    }
}
