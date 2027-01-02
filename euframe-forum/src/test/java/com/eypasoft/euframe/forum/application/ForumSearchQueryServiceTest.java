package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumSearchPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchView;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForumSearchQueryServiceTest {
    private static final ForumSearchViewer ANONYMOUS = ForumSearchViewer.anonymous();

    private ForumTopicPersistencePort topics;
    private ForumAuthorDirectoryPort authors;
    private ForumContentSanitizerPort sanitizer;
    private ForumSearchQueryService service;

    @BeforeEach
    void setUp() {
        topics = mock(ForumTopicPersistencePort.class);
        authors = mock(ForumAuthorDirectoryPort.class);
        sanitizer = mock(ForumContentSanitizerPort.class);
        when(sanitizer.stripHiddenBlocks(anyString())).thenAnswer(inv -> inv.getArgument(0));
        when(sanitizer.toExcerpt(anyString(), anyInt())).thenAnswer(inv -> inv.getArgument(0));
        service = new ForumSearchQueryService(topics, authors, sanitizer, Optional.empty());
    }

    @Test
    void zeroHitFirstPageSkipsCountAndAuthorLookup() {
        when(topics.searchPublished("needle", 0L, 10, ANONYMOUS)).thenReturn(List.of());

        PageResult<ForumSearchView.Item> result = service.search("  needle  ", 1, 10, ANONYMOUS);

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isZero();
        assertThat(result.number()).isZero();
        assertThat(result.size()).isEqualTo(10);
        verify(topics).searchPublished("needle", 0L, 10, ANONYMOUS);
        verify(topics, never()).countPublishedByKeyword(anyString(), any());
        verify(authors, never()).findByIds(any());
    }

    @Test
    void partialFirstPageDerivesTotalWithoutCounting() {
        List<TopicRecord> rows = List.of(topic(1L, 101L), topic(2L, 102L));
        when(topics.searchPublished("needle", 0L, 10, ANONYMOUS)).thenReturn(rows);
        when(authors.findByIds(Set.of(101L, 102L))).thenReturn(Map.of(
                101L, new AuthorSummary(101L, "Alice", "/a.png"),
                102L, new AuthorSummary(102L, "Bob", "/b.png")
        ));

        PageResult<ForumSearchView.Item> result = service.search("needle", 1, 10, ANONYMOUS);

        assertThat(result.content()).hasSize(2);
        assertThat(result.totalElements()).isEqualTo(2L);
        verify(topics).searchPublished("needle", 0L, 10, ANONYMOUS);
        verify(topics, never()).countPublishedByKeyword(anyString(), any());
        verify(authors).findByIds(Set.of(101L, 102L));
    }

    @Test
    void partialLaterPageDerivesTotalFromOffsetAndRowCountWithoutCounting() {
        List<TopicRecord> rows = List.of(topic(11L, 101L), topic(12L, 101L), topic(13L, 102L));
        when(topics.searchPublished("needle", 10L, 10, ANONYMOUS)).thenReturn(rows);
        when(authors.findByIds(Set.of(101L, 102L))).thenReturn(Map.of());

        PageResult<ForumSearchView.Item> result = service.search("needle", 2, 10, ANONYMOUS);

        assertThat(result.content()).hasSize(3);
        assertThat(result.totalElements()).isEqualTo(13L);
        verify(topics).searchPublished("needle", 10L, 10, ANONYMOUS);
        verify(topics, never()).countPublishedByKeyword(anyString(), any());
        verify(authors).findByIds(Set.of(101L, 102L));
    }

    @Test
    void fullPageCallsCountPublishedByKeyword() {
        List<TopicRecord> rows = List.of(topic(1L, 101L), topic(2L, 102L));
        when(topics.searchPublished("needle", 0L, 2, ANONYMOUS)).thenReturn(rows);
        when(topics.countPublishedByKeyword("needle", ANONYMOUS)).thenReturn(25L);
        when(authors.findByIds(Set.of(101L, 102L))).thenReturn(Map.of());

        PageResult<ForumSearchView.Item> result = service.search("needle", 1, 2, ANONYMOUS);

        assertThat(result.content()).hasSize(2);
        assertThat(result.totalElements()).isEqualTo(25L);
        verify(topics).searchPublished("needle", 0L, 2, ANONYMOUS);
        verify(topics).countPublishedByKeyword("needle", ANONYMOUS);
        verify(authors).findByIds(Set.of(101L, 102L));
    }

    @Test
    void outOfRangePageFallsBackToCountAndSkipsAuthorLookup() {
        when(topics.searchPublished("needle", 20L, 10, ANONYMOUS)).thenReturn(List.of());
        when(topics.countPublishedByKeyword("needle", ANONYMOUS)).thenReturn(5L);

        PageResult<ForumSearchView.Item> result = service.search("needle", 3, 10, ANONYMOUS);

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isEqualTo(5L);
        verify(topics).searchPublished("needle", 20L, 10, ANONYMOUS);
        verify(topics).countPublishedByKeyword("needle", ANONYMOUS);
        verify(authors, never()).findByIds(any());
    }

    @Test
    void externalSearchPortEmptySliceSkipsAuthorLookup() {
        ForumSearchPort searchPort = mock(ForumSearchPort.class);
        ForumSearchQueryService withPort = new ForumSearchQueryService(topics, authors, sanitizer, Optional.of(searchPort));
        when(searchPort.search("needle", new PageWindow(0, 10), ANONYMOUS))
                .thenReturn(new ForumSearchPort.SearchSlice(List.of(), 0L));

        PageResult<ForumSearchView.Item> result = withPort.search("needle", 1, 10, ANONYMOUS);

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isZero();
        verify(authors, never()).findByIds(any());
    }

    private static TopicRecord topic(long id, long authorId) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return new TopicRecord(
                id, 10L, "general", "General", authorId, "DISCUSSION", null,
                "Topic " + id, "excerpt " + id, null, "PUBLISHED", "PUBLIC",
                false, "NONE", false, 1L, 0L, 0L, 0, 0, "PUBLIC",
                now, now, now, List.of(), true, true, 0L);
    }
}
