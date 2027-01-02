package com.eypasoft.euframe.config;

import com.eypasoft.euframe.engagement.api.ArticleParticipationQuery;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentArticleParticipationAdapterTest {
    @Test
    void delegatesSingleAndBatchedParticipationQueries() {
        ArticleParticipationQuery query = mock(ArticleParticipationQuery.class);
        when(query.hasVisibleComment(1L, 10L)).thenReturn(true);
        when(query.commentedArticleIds(List.of(1L, 2L, 3L), 10L)).thenReturn(Set.of(1L, 3L));

        ContentArticleParticipationAdapter adapter = new ContentArticleParticipationAdapter(query);

        assertThat(adapter.hasVisibleComment(1L, 10L)).isTrue();
        assertThat(adapter.commentedArticleIds(List.of(1L, 2L, 3L), 10L)).containsExactlyInAnyOrder(1L, 3L);
        verify(query).hasVisibleComment(1L, 10L);
        verify(query).commentedArticleIds(List.of(1L, 2L, 3L), 10L);
    }
}
