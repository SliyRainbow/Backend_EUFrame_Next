package com.eypasoft.euframe.engagement.collection.application.port.in;

import com.eypasoft.euframe.engagement.collection.domain.CollectionFolder;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;

import java.util.List;

public interface CollectionFolderUseCase {
    List<CollectionFolder> listMine(long actorId);

    List<CollectionFolder> listByOwner(long ownerId, Long viewerId);

    CollectionFolder create(long actorId, String name, String description, CollectionVisibility visibility);

    CollectionFolder update(long actorId, long collectionId, String name, String description, CollectionVisibility visibility);

    boolean delete(long actorId, long collectionId);

    boolean addArticle(long actorId, long collectionId, long articleId);

    boolean removeArticle(long actorId, long collectionId, long articleId);

    ArticleMembership getArticleMembership(long actorId, long articleId);

    record ArticleMembership(boolean collected, List<Long> collectionIds) {
        public ArticleMembership {
            collectionIds = List.copyOf(collectionIds);
        }
    }
}
