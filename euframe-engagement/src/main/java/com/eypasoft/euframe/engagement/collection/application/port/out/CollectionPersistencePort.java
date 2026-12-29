package com.eypasoft.euframe.engagement.collection.application.port.out;

import com.eypasoft.euframe.engagement.api.CollectedArticleQuery.CollectedArticle;
import com.eypasoft.euframe.engagement.collection.domain.CollectionFolder;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;

import java.util.List;
import java.util.Optional;

public interface CollectionPersistencePort {
    boolean isInDefaultCollection(long articleId, long actorId);
    boolean addToDefaultCollection(long articleId, long actorId);
    boolean removeFromDefaultCollection(long articleId, long actorId);
    CollectionVisibility defaultVisibility(long ownerId);
    void setDefaultVisibility(long ownerId, CollectionVisibility visibility);

    long ensureDefaultCollection(long ownerId);
    List<CollectionFolder> listFolders(long ownerId, boolean publicOnly);
    Optional<CollectionFolder> findOwnedFolder(long ownerId, long collectionId);
    CollectionFolder createFolder(long ownerId, String name, String description, CollectionVisibility visibility);
    Optional<CollectionFolder> updateFolder(long ownerId, long collectionId, String name, String description, CollectionVisibility visibility);
    List<Long> deleteCustomFolder(long ownerId, long collectionId);

    boolean addArticleToCollection(long collectionId, long articleId, long actorId);
    boolean removeArticleFromCollection(long collectionId, long articleId, long actorId);
    List<Long> findArticleCollectionIds(long ownerId, long articleId);

    /** 该用户所有收藏夹里的作品，按最近一次收藏时间倒序。 */
    List<CollectedArticle> findRecentlyCollected(long ownerId, int limit);
}
