package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.port.out.ArticleParticipationPort;
import com.eypasoft.euframe.interaction.api.ArticleParticipationQuery;
import org.springframework.stereotype.Component;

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
}
