package com.eypasoft.euframe.collection.application.port.in;

public interface DefaultCollectionUseCase {
    Status getStatus(long articleId, long actorId);
    boolean add(long articleId, long actorId);
    boolean remove(long articleId, long actorId);

    record Status(boolean collected) { }
}
