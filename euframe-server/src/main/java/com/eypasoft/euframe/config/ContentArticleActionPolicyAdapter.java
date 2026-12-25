package com.eypasoft.euframe.config;

import com.eypasoft.euframe.engagement.collection.application.port.out.ArticleCollectionAccessPort;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.engagement.interaction.application.port.out.ArticleInteractionAccessPort;
import org.springframework.stereotype.Component;

/** Composition-root bridge that keeps interaction and collection independent from content internals. */
@Component
public class ContentArticleActionPolicyAdapter
        implements ArticleInteractionAccessPort, ArticleCollectionAccessPort {
    private final ContentAccessPolicy policy;

    public ContentArticleActionPolicyAdapter(ContentAccessPolicy policy) {
        this.policy = policy;
    }

    @Override
    public boolean canInteract(long articleId, Long actorId) {
        return policy.canRead(articleId, actorId);
    }

    @Override
    public boolean canCollect(long articleId, long actorId) {
        return policy.canRead(articleId, actorId);
    }
}
