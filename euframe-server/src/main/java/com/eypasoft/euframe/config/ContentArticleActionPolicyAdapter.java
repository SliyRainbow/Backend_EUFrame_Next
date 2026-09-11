package com.eypasoft.euframe.config;

import com.eypasoft.euframe.collection.application.port.out.ArticleCollectionAccessPort;
import com.eypasoft.euframe.content.application.port.in.GetArticleActionPolicyUseCase;
import com.eypasoft.euframe.interaction.application.port.out.ArticleInteractionAccessPort;
import org.springframework.stereotype.Component;

/** Composition-root bridge that keeps interaction and collection independent from content internals. */
@Component
public class ContentArticleActionPolicyAdapter
        implements ArticleInteractionAccessPort, ArticleCollectionAccessPort {
    private final GetArticleActionPolicyUseCase policy;

    public ContentArticleActionPolicyAdapter(GetArticleActionPolicyUseCase policy) {
        this.policy = policy;
    }

    @Override
    public boolean canInteract(long articleId, Long actorId) {
        return policy.isPubliclyActionable(articleId);
    }

    @Override
    public boolean canCollect(long articleId, long actorId) {
        return policy.isPubliclyActionable(articleId);
    }
}
