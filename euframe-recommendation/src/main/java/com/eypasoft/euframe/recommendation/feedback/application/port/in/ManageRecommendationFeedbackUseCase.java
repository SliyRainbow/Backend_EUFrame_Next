package com.eypasoft.euframe.recommendation.feedback.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.feedback.application.query.RecommendationFeedbackView;

import java.util.Collection;
import java.util.List;

/**
 * 「不感兴趣」：不想再看的作品、作者、标签，以及在推荐设置的「不想看的内容」里恢复它们。
 * 只影响「推荐」，不影响搜索、频道列表和关注动态。每次改动都会作废他已排好的推荐。
 */
public interface ManageRecommendationFeedbackUseCase {

    /** 只保留最近这么多部，更早的自动恢复——不感兴趣的作品是短期信号，积累太多也只是拖慢排除。 */
    int MAX_DISMISSED_ARTICLES = 2000;
    int MAX_MUTED_AUTHORS = 500;
    int MAX_MUTED_TAGS = 200;

    /** 只能标他看得到的作品：请求来自客户端，不能借它往表里塞他打不开的作品。 */
    void dismissArticle(long userId, long articleId, ContentRating viewerRating);

    void restoreArticle(long userId, long articleId);

    /** @return 恢复了几部 */
    int restoreAllArticles(long userId);

    /** 按标记时间倒序；page 从 1 开始。他现在看不到的作品不出现在列表里，但仍然生效。 */
    PageResult<RecommendationFeedbackView.DismissedArticle> dismissedArticles(
            long userId, int page, int size, ContentRating viewerRating);

    void muteAuthor(long userId, long authorId);

    void unmuteAuthor(long userId, long authorId);

    List<RecommendationFeedbackView.MutedAuthor> mutedAuthors(long userId);

    void muteTag(long userId, long tagId);

    /** tagId 可以是规范标签：他屏蔽的是后来并进它的别名也一并恢复。 */
    void unmuteTag(long userId, long tagId);

    /** 他又主动选了这些兴趣：之前屏蔽的一并恢复（最新的表态为准）。 */
    void unmuteTags(long userId, Collection<Long> tagIds);

    List<RecommendationFeedbackView.MutedTag> mutedTags(long userId);
}
