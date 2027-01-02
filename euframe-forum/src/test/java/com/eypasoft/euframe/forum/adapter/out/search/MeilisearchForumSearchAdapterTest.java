package com.eypasoft.euframe.forum.adapter.out.search;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumSearchIndexLoader;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumTopicAdapter;
import com.eypasoft.euframe.forum.application.port.out.ForumSearchPort.SearchSlice;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MeilisearchForumSearchAdapterTest {
    private static final ForumSearchViewer ANONYMOUS = ForumSearchViewer.anonymous();

    private JdbcForumTopicAdapter fallback;
    private MeilisearchForumSearchAdapter adapter;

    @BeforeEach
    void setUp() {
        fallback = mock(JdbcForumTopicAdapter.class);
        JdbcForumSearchIndexLoader indexLoader = mock(JdbcForumSearchIndexLoader.class);
        adapter = new MeilisearchForumSearchAdapter(fallback, indexLoader, Optional.empty());
    }

    @Test
    void databaseFallbackZeroHitFirstPageSkipsCount() {
        when(fallback.searchPublished("needle", 0L, 10, ANONYMOUS)).thenReturn(List.of());

        SearchSlice slice = adapter.search("needle", new PageWindow(0, 10), ANONYMOUS);

        assertThat(slice.items()).isEmpty();
        assertThat(slice.totalElements()).isZero();
        verify(fallback).searchPublished("needle", 0L, 10, ANONYMOUS);
        verify(fallback, never()).countPublishedByKeyword(anyString(), any());
    }

    @Test
    void databaseFallbackPartialFirstPageSkipsCount() {
        List<TopicRecord> rows = List.of(topic(1L), topic(2L));
        when(fallback.searchPublished("needle", 0L, 10, ANONYMOUS)).thenReturn(rows);

        SearchSlice slice = adapter.search("needle", new PageWindow(0, 10), ANONYMOUS);

        assertThat(slice.items()).hasSize(2);
        assertThat(slice.totalElements()).isEqualTo(2L);
        verify(fallback).searchPublished("needle", 0L, 10, ANONYMOUS);
        verify(fallback, never()).countPublishedByKeyword(anyString(), any());
    }

    @Test
    void databaseFallbackPartialLaterPageSkipsCount() {
        List<TopicRecord> rows = List.of(topic(11L), topic(12L));
        when(fallback.searchPublished("needle", 10L, 10, ANONYMOUS)).thenReturn(rows);

        SearchSlice slice = adapter.search("needle", new PageWindow(1, 10), ANONYMOUS);

        assertThat(slice.items()).hasSize(2);
        assertThat(slice.totalElements()).isEqualTo(12L);
        verify(fallback).searchPublished("needle", 10L, 10, ANONYMOUS);
        verify(fallback, never()).countPublishedByKeyword(anyString(), any());
    }

    @Test
    void databaseFallbackFullPageCallsCount() {
        List<TopicRecord> rows = List.of(topic(1L), topic(2L));
        when(fallback.searchPublished("needle", 0L, 2, ANONYMOUS)).thenReturn(rows);
        when(fallback.countPublishedByKeyword("needle", ANONYMOUS)).thenReturn(17L);

        SearchSlice slice = adapter.search("needle", new PageWindow(0, 2), ANONYMOUS);

        assertThat(slice.items()).hasSize(2);
        assertThat(slice.totalElements()).isEqualTo(17L);
        verify(fallback).searchPublished("needle", 0L, 2, ANONYMOUS);
        verify(fallback).countPublishedByKeyword("needle", ANONYMOUS);
    }

    @Test
    void databaseFallbackOutOfRangePageCallsCount() {
        when(fallback.searchPublished("needle", 20L, 10, ANONYMOUS)).thenReturn(List.of());
        when(fallback.countPublishedByKeyword("needle", ANONYMOUS)).thenReturn(7L);

        SearchSlice slice = adapter.search("needle", new PageWindow(2, 10), ANONYMOUS);

        assertThat(slice.items()).isEmpty();
        assertThat(slice.totalElements()).isEqualTo(7L);
        verify(fallback).searchPublished("needle", 20L, 10, ANONYMOUS);
        verify(fallback).countPublishedByKeyword("needle", ANONYMOUS);
    }

    private static TopicRecord topic(long id) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return new TopicRecord(
                id, 10L, "general", "General", 101L, "DISCUSSION", null,
                "Topic " + id, "excerpt " + id, null, "PUBLISHED", "PUBLIC",
                false, "NONE", false, 1L, 0L, 0L, 0, 0, "PUBLIC",
                now, now, now, List.of(), true, true, 0L);
    }
}
