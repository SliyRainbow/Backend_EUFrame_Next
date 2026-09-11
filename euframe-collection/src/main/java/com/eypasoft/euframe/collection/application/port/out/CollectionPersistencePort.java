package com.eypasoft.euframe.collection.application.port.out;

public interface CollectionPersistencePort {
    boolean isInDefaultCollection(long articleId, long actorId);
    boolean addToDefaultCollection(long articleId, long actorId);
    boolean removeFromDefaultCollection(long articleId, long actorId);
}
