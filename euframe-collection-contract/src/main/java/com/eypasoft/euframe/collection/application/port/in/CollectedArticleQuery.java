package com.eypasoft.euframe.collection.application.port.in;

import java.time.Instant;
import java.util.List;

/**
 * 某人最近收藏了哪些作品：推荐按它推断兴趣。
 *
 * <p>收藏事实只归 collection 模块所有，其它模块要读就经由这里，
 * 不得跨 schema 直接查 collection.collection_article。</p>
 */
public interface CollectedArticleQuery {

    /** 单次最多返回的条数；超出按此截断。 */
    int MAX_LIMIT = 500;

    /** 该用户各个收藏夹里的作品，按收藏时间倒序；同一作品在多个收藏夹里只算最近的一次。 */
    List<CollectedArticle> recentlyCollected(long userId, int limit);

    record CollectedArticle(long articleId, Instant collectedAt) { }
}
