package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcContentAdministrationAdapterTest {

    @Test
    @SuppressWarnings("unchecked")
    void findShortCircuitsCountOnPartialFirstPageAndBatchesChapterCount() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        ContentAdministrationView.Item item = sampleItem(101L);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(item));
        JdbcContentAdministrationAdapter adapter = new JdbcContentAdministrationAdapter(jdbc);

        PageResult<ContentAdministrationView.Item> page =
                adapter.find(ArticleType.LITERATURE, ArticleStatus.PUBLISHED, "starlight", new PageWindow(0, 10));

        assertThat(page.totalElements()).isEqualTo(1L);
        assertThat(page.content()).containsExactly(item);
        verify(jdbc, never()).queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class));
        verify(jdbc, never()).queryForObject(anyString(), anyMap(), eq(Long.class));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        String sql = sqlCaptor.getValue();
        assertThat(sql).contains("LEFT JOIN (");
        assertThat(sql).contains("GROUP BY lc.article_id");
        assertThat(sql).contains("COALESCE(lcc.chapter_count, 0)");
        assertThat(sql).doesNotContain("WHERE lc.article_id = a.id");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findShortCircuitsCountOnEmptyFirstPage() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        JdbcContentAdministrationAdapter adapter = new JdbcContentAdministrationAdapter(jdbc);

        PageResult<ContentAdministrationView.Item> page =
                adapter.find(null, null, null, new PageWindow(0, 20));

        assertThat(page.totalElements()).isEqualTo(0L);
        assertThat(page.content()).isEmpty();
        verify(jdbc, never()).queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findQueriesCountWhenFirstPageIsFullOrOffsetIsNonZero() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(sampleItem(1L), sampleItem(2L)))
                .thenReturn(List.of(sampleItem(3L)));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(5L);
        JdbcContentAdministrationAdapter adapter = new JdbcContentAdministrationAdapter(jdbc);

        PageResult<ContentAdministrationView.Item> fullFirstPage =
                adapter.find(null, null, null, new PageWindow(0, 2));
        PageResult<ContentAdministrationView.Item> secondPage =
                adapter.find(null, null, null, new PageWindow(1, 2));

        assertThat(fullFirstPage.totalElements()).isEqualTo(5L);
        assertThat(secondPage.totalElements()).isEqualTo(5L);
        verify(jdbc, times(2)).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReviewQueueShortCircuitsCountOnPartialFirstPageAndBatchesChapterCount() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        ContentAdministrationView.QueueItem item = sampleQueueItem(201L);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(item));
        JdbcContentAdministrationAdapter adapter = new JdbcContentAdministrationAdapter(jdbc);

        PageResult<ContentAdministrationView.QueueItem> page =
                adapter.findReviewQueue(ArticleType.LITERATURE, null, new PageWindow(0, 10));

        assertThat(page.totalElements()).isEqualTo(1L);
        assertThat(page.content()).containsExactly(item);
        verify(jdbc, never()).queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class));
        verify(jdbc, never()).queryForObject(anyString(), anyMap(), eq(Long.class));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        String sql = sqlCaptor.getValue();
        assertThat(sql).contains("LEFT JOIN (");
        assertThat(sql).contains("GROUP BY lc.article_id");
        assertThat(sql).contains("COALESCE(lcc.chapter_count, 0)");
        assertThat(sql).doesNotContain("WHERE lc.article_id = a.id");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReviewQueueCombinesBothSubCountsIntoSingleRoundTripWhenFilteredByType() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(sampleQueueItem(201L), sampleQueueItem(202L)));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(7L);
        JdbcContentAdministrationAdapter adapter = new JdbcContentAdministrationAdapter(jdbc);

        PageResult<ContentAdministrationView.QueueItem> page =
                adapter.findReviewQueue(ArticleType.LITERATURE, null, new PageWindow(0, 2));

        assertThat(page.totalElements()).isEqualTo(7L);
        ArgumentCaptor<String> countSqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(1)).queryForObject(
                countSqlCaptor.capture(), any(MapSqlParameterSource.class), eq(Long.class));
        String countSql = countSqlCaptor.getValue();
        assertThat(countSql).contains("FROM content.article a");
        assertThat(countSql).contains("FROM content.article_revision revision");
        assertThat(countSql).contains("a.article_type = :type");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReviewRecordUsesSingleLateralJoinWithFilteredCount() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), anyMap(), any(RowMapper.class))).thenReturn(List.of());
        JdbcContentAdministrationAdapter adapter = new JdbcContentAdministrationAdapter(jdbc);

        assertThat(adapter.findReviewRecord(99L)).isEmpty();

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), eq(Map.of("articleId", 99L)), any(RowMapper.class));
        String sql = sqlCaptor.getValue();
        assertThat(sql).contains("LEFT JOIN LATERAL (");
        assertThat(sql).contains("COUNT(*) AS submission_count");
        assertThat(sql).contains("COUNT(*) FILTER (WHERE x.status = 'REJECTED') AS rejected_count");
        assertThat(sql.indexOf("FROM content.article x"))
                .isEqualTo(sql.lastIndexOf("FROM content.article x"));
    }

    @Test
    void findUsableReviewImageIdsShortCircuitsEmptyAndNullAssetIds() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        JdbcContentAdministrationAdapter adapter = new JdbcContentAdministrationAdapter(jdbc);

        assertThat(adapter.findUsableReviewImageIds(11L, List.of(), 7L)).isEmpty();
        assertThat(adapter.findUsableReviewImageIds(11L, null, 7L)).isEmpty();
        verify(jdbc, never()).query(anyString(), anyMap(), any(RowMapper.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findUsableReviewImageIdsRunsSingleBulkQueryWithDeduplicatedIds() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), anyMap(), any(RowMapper.class))).thenReturn(List.of(51L, 88L));
        JdbcContentAdministrationAdapter adapter = new JdbcContentAdministrationAdapter(jdbc);

        Set<Long> usable = adapter.findUsableReviewImageIds(11L, List.of(51L, 52L, 51L, 88L), 7L);

        assertThat(usable).containsExactlyInAnyOrder(51L, 88L);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, Object>> paramsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(jdbc, times(1)).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));
        assertThat(sqlCaptor.getValue())
                .contains("FROM content.article a")
                .contains("JOIN content.media_asset m")
                .contains("m.id IN (:assetIds)")
                .contains("m.owner_id IN (a.author_id, :reviewerId)")
                .contains("a.id = :articleId AND a.deleted_at IS NULL")
                .contains("m.status = 'READY' AND m.media_kind = 'IMAGE'");
        assertThat(paramsCaptor.getValue().get("articleId")).isEqualTo(11L);
        assertThat(paramsCaptor.getValue().get("reviewerId")).isEqualTo(7L);
        assertThat((Iterable<Long>) paramsCaptor.getValue().get("assetIds"))
                .containsExactly(51L, 52L, 88L);
    }

    private static ContentAdministrationView.Item sampleItem(long id) {
        Instant now = Instant.parse("2026-08-01T10:00:00Z");
        return new ContentAdministrationView.Item(
                id, 10L, "author", "Author", "Title " + id, "Summary", null, null,
                ArticleType.LITERATURE, ArticleStatus.PUBLISHED, 0L, 0L, now, now, null, null, 2, 1000);
    }

    private static ContentAdministrationView.QueueItem sampleQueueItem(long id) {
        Instant now = Instant.parse("2026-08-01T10:00:00Z");
        return new ContentAdministrationView.QueueItem(
                id, ContentAdministrationView.ReviewSubject.SUBMISSION, ArticleType.LITERATURE,
                "Title " + id, 10L, "author", "Author", null, now, 1L, 2, 1000);
    }
}
