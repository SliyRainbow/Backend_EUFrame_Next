package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.port.out.ArticleParticipationPort;
import com.eypasoft.euframe.engagement.api.ArticleParticipationQuery;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;

@Component
public class ContentArticleParticipationAdapter implements ArticleParticipationPort {
    private final ArticleParticipationQuery participation;

    public ContentArticleParticipationAdapter(ArticleParticipationQuery participation) {
        this.participation = participation;
    }

    @Override
    public boolean hasVisibleComment(long articleId, long userId) {
        return participation.hasVisibleComment(articleId, userId);
    }

    @Override
    public Set<Long> commentedArticleIds(Collection<Long> articleIds, long userId) {
        return participation.commentedArticleIds(articleIds, userId);
    }
}
