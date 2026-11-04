package com.eypasoft.euframe.recommendation.feedback.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** 不感兴趣的三张表。写入都是幂等的：重复标记只刷新时间。 */
public interface RecommendationFeedbackPort {

    /** (作品 / 作者 / 标签 id, 标记时间)，按标记时间倒序。 */
    record Entry(long id, Instant at) { }

    void dismissArticle(long userId, long articleId, Instant at);

    /** 只留最近 keep 部，更早的删掉。 */
    void trimDismissedArticles(long userId, int keep);

    void restoreArticle(long userId, long articleId);

    int restoreAllArticles(long userId);

    PageResult<Entry> findDismissedArticles(long userId, PageWindow page);

    List<Long> recentDismissedArticleIds(long userId, int limit);

    void muteAuthor(long userId, long authorId, Instant at);

    void unmuteAuthor(long userId, long authorId);

    boolean isAuthorMuted(long userId, long authorId);

    List<Entry> findMutedAuthors(long userId);

    void muteTag(long userId, long tagId, Instant at);

    void unmuteTags(long userId, Collection<Long> tagIds);

    List<Entry> findMutedTags(long userId);
}
