package com.eypasoft.euframe.content.application.port.in;

/** Public content policy boundary used by interaction and collection adapters. */
public interface GetArticleActionPolicyUseCase {
    boolean isPubliclyActionable(long articleId);
}
