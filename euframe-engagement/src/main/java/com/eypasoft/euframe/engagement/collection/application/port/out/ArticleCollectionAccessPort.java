package com.eypasoft.euframe.engagement.collection.application.port.out;

/** Cross-module policy port supplied by the server composition root. */
public interface ArticleCollectionAccessPort {
    boolean canCollect(long articleId, long actorId);
}
