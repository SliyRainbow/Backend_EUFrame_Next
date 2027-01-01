package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentSearchReader.ResolvedTagFilter;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader.SearchRow;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class JdbcContentSearchReaderTest {

    @Test
    void returnsEmptyPresentFilterWithoutQueryingDatabaseWhenInputsAreEmptyOrNull() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> emptyLists = reader.resolveTagFilter(List.of(), List.of());
        Optional<ResolvedTagFilter> nullInputs = reader.resolveTagFilter(null, null);
        Optional<ResolvedTagFilter> blankInputs = reader.resolveTagFilter(Arrays.asList(" ", null), List.of("   "));

        assertThat(emptyLists).contains(new ResolvedTagFilter(Set.of(), Set.of()));
        assertThat(nullInputs).contains(new ResolvedTagFilter(Set.of(), Set.of()));
        assertThat(blankInputs).contains(new ResolvedTagFilter(Set.of(), Set.of()));
        verifyNoInteractions(jdbc);
    }

    @Test
    void mergesAliasesAndPreservesDeterministicIterationOrder() {
        NamedParameterJdbcTemplate jdbc = mockJdbcTagResolution(Map.of(
                "alias_a1", 10L,
                "alias_a2", 10L,
                "tag_b", 20L,
                "tag_c", 30L,
                "exc_alias_1", 40L,
                "exc_alias_2", 40L,
                "exc_b", 50L
        ));
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> resolved = reader.resolveTagFilter(
                List.of("Tag_B", " alias_a1 ", "alias_a2", "tag_c"),
                List.of("exc_b", "EXC_ALIAS_1", "exc_alias_2")
        );

        assertThat(resolved).isPresent();
        assertThat(resolved.get().includeTagIds()).containsExactly(20L, 10L, 30L);
        assertThat(resolved.get().excludeTagIds()).containsExactly(50L, 40L);
    }

    @Test
    void returnsEmptyWhenAnyIncludeTagIsUnknown() {
        NamedParameterJdbcTemplate jdbc = mockJdbcTagResolution(Map.of(
                "known_inc", 10L,
                "known_exc", 20L
        ));
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> resolved = reader.resolveTagFilter(
                List.of("known_inc", "unknown_inc"),
                List.of("known_exc")
        );

        assertThat(resolved).isEmpty();
    }

    @Test
    void ignoresUnknownExcludeTagsWhileResolvingKnownTags() {
        NamedParameterJdbcTemplate jdbc = mockJdbcTagResolution(Map.of(
                "tag_a", 10L,
                "exc_known", 30L
        ));
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> resolvedWithInclude = reader.resolveTagFilter(
                List.of("tag_a"),
                List.of("unknown_exc", "exc_known")
        );
        Optional<ResolvedTagFilter> resolvedOnlyUnknownExclude = reader.resolveTagFilter(
                List.of(),
                List.of("unknown_exc")
        );

        assertThat(resolvedWithInclude).isPresent();
        assertThat(resolvedWithInclude.get().includeTagIds()).containsExactly(10L);
        assertThat(resolvedWithInclude.get().excludeTagIds()).containsExactly(30L);
        assertThat(resolvedOnlyUnknownExclude).isPresent();
        assertThat(resolvedOnlyUnknownExclude.get().includeTagIds()).isEmpty();
        assertThat(resolvedOnlyUnknownExclude.get().excludeTagIds()).isEmpty();
    }

    @Test
    void returnsEmptyWhenIncludeAndExcludeOverlapAfterCanonicalAliasResolution() {
        NamedParameterJdbcTemplate jdbc = mockJdbcTagResolution(Map.of(
                "alias_a", 10L,
                "canonical_a", 10L,
                "tag_b", 20L
        ));
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> resolved = reader.resolveTagFilter(
                List.of("tag_b", "alias_a"),
                List.of("canonical_a")
        );

        assertThat(resolved).isEmpty();
    }

    @Test
    void hydrateVisibleTitlesByIdsReturnsEmptyWithoutQueryingDatabaseWhenIdsAreEmptyOrNull() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        assertThat(reader.hydrateVisibleTitlesByIds(null, ContentRating.GENERAL)).isEmpty();
        assertThat(reader.hydrateVisibleTitlesByIds(List.of(), ContentRating.GENERAL)).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    void hydrateVisibleTitlesByIdsRunsSingleLightweightArticleQueryPreservesOrderAndFiltersBlankTitles() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        doAnswer(invocation -> {
            RowCallbackHandler handler = invocation.getArgument(2);
            List<Map.Entry<Long, String>> dbRows = List.of(
                    Map.entry(100L, "Title 100"),
                    Map.entry(200L, "   "),
                    Map.entry(300L, "Title 300")
            );
            for (Map.Entry<Long, String> entry : dbRows) {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getLong("id")).thenReturn(entry.getKey());
                when(rs.getString("title")).thenReturn(entry.getValue());
                handler.processRow(rs);
            }
            ResultSet nullTitleRow = mock(ResultSet.class);
            when(nullTitleRow.getLong("id")).thenReturn(400L);
            when(nullTitleRow.getString("title")).thenReturn(null);
            handler.processRow(nullTitleRow);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        Map<Long, String> result = reader.hydrateVisibleTitlesByIds(
                List.of(300L, 100L, 200L, 400L, 500L), ContentRating.GENERAL);

        assertThat(List.copyOf(result.keySet())).containsExactly(300L, 100L);
        assertThat(List.copyOf(result.values())).containsExactly("Title 300", "Title 100");

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, times(1)).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowCallbackHandler.class));
        verifyNoMoreInteractions(jdbc);

        String sql = sqlCaptor.getValue();
        assertThat(sql).startsWith("SELECT a.id, a.title FROM content.article a WHERE a.id IN (:articleIds) AND ");
        assertThat(sql).contains(ContentVisibilitySql.VISIBLE_TO_VIEWER);
        assertThat(sql).doesNotContainIgnoringCase("JOIN");
        assertThat(sql).doesNotContainIgnoringCase("LATERAL");
        assertThat(sql).doesNotContainIgnoringCase("game_platform");
        assertThat(sql).doesNotContainIgnoringCase("game_screenshot");
        assertThat(paramsCaptor.getValue().getValue("articleIds")).isEqualTo(List.of(300L, 100L, 200L, 400L, 500L));
        assertThat(paramsCaptor.getValue().getValue("viewerRatings")).isEqualTo(ContentRating.GENERAL.atMostNames());
    }

    @Test
    @SuppressWarnings("unchecked")
    void findOwnedUsesLateRowLookupAndSkipsCountOnShortFirstPage() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        Instant updatedAt = Instant.parse("2026-06-01T12:00:00Z");
        List<SearchRow> rows = List.of(
                searchRow(202L, 42L, ArticleType.VIDEO, updatedAt),
                searchRow(101L, 42L, ArticleType.LITERATURE, updatedAt.minusSeconds(60))
        );
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(rows);

        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        PageResult<SearchRow> result = reader.findOwned(42L, null, new PageWindow(0, 10));

        assertThat(result.content()).containsExactlyElementsOf(rows);
        assertThat(result.totalElements()).isEqualTo(2L);
        assertThat(result.totalPages()).isEqualTo(1);
        assertThat(result.first()).isTrue();
        assertThat(result.last()).isTrue();

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, times(1)).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));
        verifyNoMoreInteractions(jdbc);

        String sql = sqlCaptor.getValue();
        int cteStart = sql.indexOf("WITH selected AS MATERIALIZED (");
        int outerFrom = sql.indexOf("FROM selected JOIN LATERAL (SELECT * FROM content.article WHERE id=selected.id OFFSET 0) a ON TRUE");
        assertThat(cteStart).isGreaterThanOrEqualTo(0);
        assertThat(outerFrom).isGreaterThan(cteStart);

        String ctePart = sql.substring(cteStart, sql.indexOf(")", cteStart));
        String outerPart = sql.substring(outerFrom);
        assertThat(ctePart).contains("SELECT a.id, a.updated_at");
        assertThat(ctePart).contains("FROM content.article a");
        assertThat(ctePart).contains("a.author_id = :ownerId");
        assertThat(ctePart).contains("a.deleted_at IS NULL");
        assertThat(ctePart).contains("ORDER BY a.updated_at DESC, a.id DESC");
        assertThat(ctePart).contains("LIMIT :limit OFFSET :offset");
        assertThat(ctePart).doesNotContainIgnoringCase("JOIN");
        assertThat(ctePart).doesNotContainIgnoringCase("LATERAL");
        assertThat(ctePart).doesNotContain("article_type = :articleType");
        assertThat(outerPart).endsWith("ORDER BY selected.updated_at DESC, selected.id DESC ");

        MapSqlParameterSource params = paramsCaptor.getValue();
        assertThat(params.getValue("ownerId")).isEqualTo(42L);
        assertThat(params.getValue("limit")).isEqualTo(10);
        assertThat(params.getValue("offset")).isEqualTo(0L);
        assertThat(params.hasValue("articleType")).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void findOwnedAppliesArticleTypeFilterAndCountsWhenFirstPageIsFull() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        Instant updatedAt = Instant.parse("2026-06-01T12:00:00Z");
        List<SearchRow> rows = List.of(
                searchRow(302L, 42L, ArticleType.VIDEO, updatedAt),
                searchRow(301L, 42L, ArticleType.VIDEO, updatedAt)
        );
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(rows);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(5L);

        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        PageResult<SearchRow> result = reader.findOwned(42L, ArticleType.VIDEO, new PageWindow(0, 2));

        assertThat(result.content()).containsExactlyElementsOf(rows);
        assertThat(result.totalElements()).isEqualTo(5L);
        assertThat(result.totalPages()).isEqualTo(3);
        assertThat(result.first()).isTrue();
        assertThat(result.last()).isFalse();

        ArgumentCaptor<String> pageSqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> pageParamsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        ArgumentCaptor<String> countSqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> countParamsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, times(1)).query(pageSqlCaptor.capture(), pageParamsCaptor.capture(), any(RowMapper.class));
        verify(jdbc, times(1)).queryForObject(countSqlCaptor.capture(), countParamsCaptor.capture(), eq(Long.class));
        verifyNoMoreInteractions(jdbc);

        String pageSql = pageSqlCaptor.getValue();
        String ctePart = pageSql.substring(0, pageSql.indexOf(")"));
        assertThat(ctePart).contains("a.article_type = :articleType");
        assertThat(countSqlCaptor.getValue()).contains("SELECT COUNT(*) FROM content.article a WHERE ");
        assertThat(countSqlCaptor.getValue()).contains("a.author_id = :ownerId");
        assertThat(countSqlCaptor.getValue()).contains("a.deleted_at IS NULL");
        assertThat(countSqlCaptor.getValue()).contains("a.article_type = :articleType");
        assertThat(pageParamsCaptor.getValue().getValue("articleType")).isEqualTo("VIDEO");
        assertThat(countParamsCaptor.getValue().getValue("articleType")).isEqualTo("VIDEO");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findOwnedSkipsCountAndGameEnrichmentOnEmptyFirstPage() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        PageResult<SearchRow> result = reader.findOwned(42L, ArticleType.GAME, new PageWindow(0, 10));

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isEqualTo(0L);
        assertThat(result.totalPages()).isEqualTo(0);
        assertThat(result.empty()).isTrue();
        verify(jdbc, times(1)).query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class));
        verifyNoMoreInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findOwnedRunsCountOnPositiveOffsetEvenWhenPageIsEmpty() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(12L);

        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        PageResult<SearchRow> result = reader.findOwned(42L, ArticleType.GAME, new PageWindow(2, 10));

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isEqualTo(12L);
        assertThat(result.totalPages()).isEqualTo(2);
        assertThat(result.number()).isEqualTo(2);
        assertThat(result.first()).isFalse();
        assertThat(result.last()).isTrue();

        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, times(1)).query(anyString(), paramsCaptor.capture(), any(RowMapper.class));
        verify(jdbc, times(1)).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class));
        verifyNoMoreInteractions(jdbc);

        assertThat(paramsCaptor.getValue().getValue("offset")).isEqualTo(20L);
        assertThat(paramsCaptor.getValue().getValue("limit")).isEqualTo(10);
        assertThat(paramsCaptor.getValue().getValue("articleType")).isEqualTo("GAME");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findOwnedPreservesUpdatedAtAndIdTieBreakingAndCountsOnPositiveOffsetPartialPage() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        Instant sameUpdatedAt = Instant.parse("2026-06-01T12:00:00Z");
        List<SearchRow> rows = List.of(
                searchRow(500L, 42L, ArticleType.GALLERY, sameUpdatedAt),
                searchRow(400L, 42L, ArticleType.GALLERY, sameUpdatedAt)
        );
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(rows);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(7L);

        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        PageResult<SearchRow> result = reader.findOwned(42L, null, new PageWindow(1, 5));

        assertThat(result.content()).extracting(SearchRow::id).containsExactly(500L, 400L);
        assertThat(result.totalElements()).isEqualTo(7L);
        assertThat(result.totalPages()).isEqualTo(2);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(1)).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        verify(jdbc, times(1)).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class));
        verifyNoMoreInteractions(jdbc);

        String sql = sqlCaptor.getValue();
        assertThat(sql).contains("ORDER BY a.updated_at DESC, a.id DESC");
        assertThat(sql).contains("ORDER BY selected.updated_at DESC, selected.id DESC");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findByAuthorUsesUncorrelatedTagArrayInitPlanAndEscapesWildcards() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        PageResult<SearchRow> result = reader.findByAuthor(
                42L, ArticleType.MUSIC, AuthorWorkSort.LATEST, " 100%_\\test ",
                new PageWindow(0, 10), ContentRating.GENERAL);

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isZero();

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, times(1)).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));
        verifyNoMoreInteractions(jdbc);

        String sql = sqlCaptor.getValue();
        String matchedCte = sql.substring(0, sql.indexOf("), total_count AS"));
        assertThat(matchedCte).contains("a.title ILIKE :keywordPattern ESCAPE '\\'");
        assertThat(matchedCte).contains("OR a.id = ANY(ARRAY(");
        assertThat(matchedCte).contains("SELECT at.article_id");
        assertThat(matchedCte).contains("WHERE t.name ILIKE :keywordPattern ESCAPE '\\'");
        assertThat(matchedCte).doesNotContain("OR EXISTS");
        assertThat(matchedCte).doesNotContain("WHERE at.article_id = a.id");
        assertThat(paramsCaptor.getValue().getValue("keywordPattern")).isEqualTo("%100\\%\\_\\\\test%");
        assertThat(paramsCaptor.getValue().getValue("articleType")).isEqualTo("MUSIC");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findFavoritesUsesUncorrelatedTagArrayInitPlanAndPreservesVisibilityPredicates() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());
        PageResult<SearchRow> result = reader.findFavorites(
                42L, 99L, 7L, ArticleType.VIDEO, "tag%_\\key",
                new PageWindow(0, 10), ContentRating.GENERAL);

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isZero();

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, times(1)).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));
        verifyNoMoreInteractions(jdbc);

        String sql = sqlCaptor.getValue();
        String matchedCte = sql.substring(0, sql.indexOf("), total_count AS"));
        assertThat(matchedCte).contains("AND (collection.visibility = 'PUBLIC' OR collection.owner_id = :viewerId)");
        assertThat(matchedCte).contains("AND (a.visibility = 'PUBLIC' OR collection.owner_id = :viewerId)");
        assertThat(matchedCte).contains("OR a.id = ANY(ARRAY(");
        assertThat(matchedCte).doesNotContain("OR EXISTS");
        assertThat(matchedCte).doesNotContain("WHERE at.article_id = a.id");
        assertThat(paramsCaptor.getValue().getValue("keywordPattern")).isEqualTo("%tag\\%\\_\\\\key%");
        assertThat(paramsCaptor.getValue().getValue("collectionId")).isEqualTo(7L);
    }

    private static SearchRow searchRow(long id, long authorId, ArticleType type, Instant updatedAt) {
        ContentFeedReader.PreviewData preview = switch (type) {
            case VIDEO -> new ContentFeedReader.VideoData(120_000L);
            case MUSIC -> new ContentFeedReader.MusicData("Artist", "Album", 180_000L);
            case LITERATURE -> new ContentFeedReader.LiteratureData(1500, 5);
            case GALLERY -> new ContentFeedReader.GalleryData("GRID");
            case GAME -> new ContentFeedReader.GameData("Godot");
        };
        return new SearchRow(
                id,
                authorId,
                "Title " + id,
                "Summary " + id,
                null,
                type,
                ArticleStatus.DRAFT,
                ContentRating.GENERAL,
                List.of(),
                0L,
                0L,
                updatedAt.minusSeconds(3600),
                updatedAt,
                preview,
                0L,
                0L,
                null
        );
    }

    private static NamedParameterJdbcTemplate mockJdbcTagResolution(Map<String, Long> tagToCanonicalId) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        doAnswer(invocation -> {
            MapSqlParameterSource params = invocation.getArgument(1);
            RowCallbackHandler handler = invocation.getArgument(2);
            @SuppressWarnings("unchecked")
            List<String> requested = (List<String>) params.getValue("tags");
            if (requested != null) {
                for (String tag : requested) {
                    Long canonicalId = tagToCanonicalId.get(tag);
                    if (canonicalId == null) continue;
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getString("normalized_name")).thenReturn(tag);
                    when(rs.getLong("canonical_id")).thenReturn(canonicalId);
                    handler.processRow(rs);
                }
            }
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));
        return jdbc;
    }
}
