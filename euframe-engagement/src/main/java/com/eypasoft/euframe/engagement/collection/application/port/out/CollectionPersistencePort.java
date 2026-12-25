package com.eypasoft.euframe.engagement.collection.application.port.out;

import com.eypasoft.euframe.engagement.api.CollectedArticleQuery.CollectedArticle;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;

import java.util.List;

public interface CollectionPersistencePort {
    boolean isInDefaultCollection(long articleId, long actorId);
    boolean addToDefaultCollection(long articleId, long actorId);
    boolean removeFromDefaultCollection(long articleId, long actorId);
    CollectionVisibility defaultVisibility(long ownerId);
    void setDefaultVisibility(long ownerId, CollectionVisibility visibility);

    /** 该用户所有收藏夹里的作品，按最近一次收藏时间倒序。 */
    List<CollectedArticle> findRecentlyCollected(long ownerId, int limit);
}
