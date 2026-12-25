package com.eypasoft.euframe.engagement.collection.application.port.in;

import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;

public interface DefaultCollectionUseCase {
    Status getStatus(long articleId, long actorId);
    boolean add(long articleId, long actorId);
    boolean remove(long articleId, long actorId);
    Settings getSettings(long actorId);
    Settings updateSettings(long actorId, CollectionVisibility visibility);

    record Status(boolean collected) { }
    record Settings(CollectionVisibility visibility) { }
}
