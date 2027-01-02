package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.adapter.out.persistence.TagSynonymMemoryCache.EquivalenceGroup;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SearchKeywordPlanTest {

    @Test
    void returnsTrueAndBindsNoParametersWhenKeywordIsBlankOrNull() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of());

        for (String raw : new String[]{null, "", "   \t\n  "}) {
            SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, raw);
            MapSqlParameterSource suggestionParams = new MapSqlParameterSource();
            MapSqlParameterSource matchParams = new MapSqlParameterSource();

            assertThat(plan.isEmpty()).isTrue();
            assertThat(plan.buildSuggestionMatchPredicate(suggestionParams)).isEqualTo("TRUE");
            assertThat(plan.buildMatchPredicate(matchParams)).isEqualTo("TRUE");
            assertThat(suggestionParams.getValues()).isEmpty();
            assertThat(matchParams.getValues()).isEmpty();
        }
    }

    @Test
    void buildSuggestionMatchPredicateUsesThreeWayUnionWithoutCorrelatedExists() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of());

        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, "pony_100%\\art");
        MapSqlParameterSource params = new MapSqlParameterSource();

        String sql = plan.buildSuggestionMatchPredicate(params);

        assertThat(sql).startsWith("a.id IN (");
        assertThat(sql).contains("SELECT matched.id FROM content.article matched");
        assertThat(sql).contains("WHERE matched.status = 'PUBLISHED' AND matched.visibility = 'PUBLIC' AND matched.deleted_at IS NULL");
        assertThat(sql).contains("AND (matched.title ILIKE :kw_0_0 ESCAPE '\\')");
        assertThat(sql).contains("UNION\n    SELECT at.article_id FROM content.article_tag at");
        assertThat(sql).contains("JOIN content.tag t ON t.id = at.tag_id");
        assertThat(sql).contains("WHERE (t.name ILIKE :kw_0_0 ESCAPE '\\')");
        assertThat(sql).contains("UNION\n    SELECT cr.article_id FROM content.article_credit cr");
        assertThat(sql).contains("WHERE (cr.credited_name ILIKE :kw_0_0 ESCAPE '\\')");
        assertThat(sql).doesNotContainIgnoringCase("EXISTS");
        assertThat(sql).doesNotContain("a.title ILIKE");
        assertThat(sql).doesNotContain("canonicalTag_");
        assertThat(params.getValue("kw_0_0")).isEqualTo("%pony\\_100\\%\\\\art%");
        assertThat(params.hasValue("canonicalTag_0")).isFalse();
    }

    @Test
    void buildSuggestionMatchPredicateExpandsSynonymsAndAppendsCanonicalTagUnionBranch() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        EquivalenceGroup twilightGroup = new EquivalenceGroup(42L, List.of("Twilight Sparkle", "紫悦"));
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of(
                "twilight sparkle", twilightGroup,
                "紫悦", twilightGroup
        ));

        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, "Twilight Sparkle");
        MapSqlParameterSource params = new MapSqlParameterSource();

        String sql = plan.buildSuggestionMatchPredicate(params);

        assertThat(sql).doesNotContainIgnoringCase("EXISTS");
        assertThat(sql).contains("matched.title ILIKE :kw_0_0 ESCAPE '\\' OR matched.title ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(sql).contains("t.name ILIKE :kw_0_0 ESCAPE '\\' OR t.name ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(sql).contains("cr.credited_name ILIKE :kw_0_0 ESCAPE '\\' OR cr.credited_name ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(sql).contains("UNION SELECT at.article_id FROM content.article_tag at WHERE at.tag_id = :canonicalTag_0");
        assertThat(params.getValue("kw_0_0")).isEqualTo("%Twilight Sparkle%");
        assertThat(params.getValue("kw_0_1")).isEqualTo("%紫悦%");
        assertThat(params.getValue("canonicalTag_0")).isEqualTo(42L);
    }

    @Test
    void buildSuggestionMatchPredicateIntersectsMultipleTokensWithoutCorrelatedExists() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        EquivalenceGroup ponyGroup = new EquivalenceGroup(7L, List.of("MLP", "小马"));
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of(
                "mlp", ponyGroup,
                "小马", ponyGroup
        ));

        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, "MLP soundtrack");
        MapSqlParameterSource params = new MapSqlParameterSource();

        String sql = plan.buildSuggestionMatchPredicate(params);
        String[] clauses = sql.split("\n AND ");

        assertThat(clauses).hasSize(2);
        assertThat(sql).doesNotContainIgnoringCase("EXISTS");

        assertThat(clauses[0]).startsWith("a.id IN (");
        assertThat(clauses[0]).contains("matched.title ILIKE :kw_0_0 ESCAPE '\\' OR matched.title ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(clauses[0]).contains("UNION SELECT at.article_id FROM content.article_tag at WHERE at.tag_id = :canonicalTag_0");

        assertThat(clauses[1]).startsWith("a.id IN (");
        assertThat(clauses[1]).contains("matched.title ILIKE :kw_1_0 ESCAPE '\\'");
        assertThat(clauses[1]).contains("t.name ILIKE :kw_1_0 ESCAPE '\\'");
        assertThat(clauses[1]).contains("cr.credited_name ILIKE :kw_1_0 ESCAPE '\\'");
        assertThat(clauses[1]).doesNotContain("canonicalTag_1");

        assertThat(params.getValue("kw_0_0")).isEqualTo("%MLP%");
        assertThat(params.getValue("kw_0_1")).isEqualTo("%小马%");
        assertThat(params.getValue("canonicalTag_0")).isEqualTo(7L);
        assertThat(params.getValue("kw_1_0")).isEqualTo("%soundtrack%");
    }

    @Test
    void buildSuggestionMatchPredicateMaintainsParameterAndUnionParityWithFullMatchPredicate() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        EquivalenceGroup group = new EquivalenceGroup(99L, List.of("Equestria", "小马利亚"));
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of(
                "equestria", group,
                "小马利亚", group
        ));

        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, "Equestria music");
        MapSqlParameterSource suggestionParams = new MapSqlParameterSource();
        MapSqlParameterSource fullParams = new MapSqlParameterSource();

        String suggestionSql = plan.buildSuggestionMatchPredicate(suggestionParams);
        String fullSql = plan.buildMatchPredicate(fullParams);

        assertThat(suggestionSql).doesNotContainIgnoringCase("EXISTS");
        assertThat(fullSql).doesNotContainIgnoringCase("EXISTS");
        assertThat(suggestionSql).doesNotContain("content.literature_chapter");
        assertThat(suggestionSql).doesNotContain("content.music_track");
        assertThat(suggestionSql).doesNotContain("content.music_article");
        assertThat(suggestionSql).doesNotContain("content.game_article");

        assertThat(fullSql).contains("content.article_credit");
        assertThat(fullSql).contains("content.music_track");
        assertThat(fullSql).contains("content.music_article");
        assertThat(fullSql).contains("content.game_article");

        for (Map.Entry<String, Object> entry : suggestionParams.getValues().entrySet()) {
            assertThat(fullParams.getValue(entry.getKey())).isEqualTo(entry.getValue());
        }
    }

    @Test
    void buildRelevanceScoreExpressionReturnsZeroWhenKeywordIsBlankOrNull() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of());

        for (String raw : new String[]{null, "", "   \t\n  "}) {
            SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, raw);
            MapSqlParameterSource params = new MapSqlParameterSource();

            assertThat(plan.buildRelevanceScoreExpression(params)).isEqualTo("0");
            assertThat(params.getValues()).isEmpty();
        }
    }

    @Test
    void buildRelevanceScoreExpressionUsesSingleUncorrelatedAnyArrayUnionWithoutExists() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of());

        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, "pony_100%\\art");
        MapSqlParameterSource params = new MapSqlParameterSource();

        String sql = plan.buildRelevanceScoreExpression(params);

        assertThat(sql).contains("a.id = ANY(ARRAY(");
        assertThat(sql).doesNotContainIgnoringCase("EXISTS");
        assertThat(sql).doesNotContain("= a.id");
        assertThat(sql).contains("SELECT at.article_id FROM content.article_tag at");
        assertThat(sql).contains("JOIN content.tag t ON t.id = at.tag_id");
        assertThat(sql).contains("WHERE (t.name ILIKE :kw_0_0 ESCAPE '\\')");
        assertThat(sql).contains("SELECT cr.article_id FROM content.article_credit cr");
        assertThat(sql).contains("WHERE (cr.credited_name ILIKE :kw_0_0 ESCAPE '\\')");
        assertThat(sql).contains("SELECT ma.article_id FROM content.music_article ma");
        assertThat(sql).contains("WHERE (ma.album_title ILIKE :kw_0_0 ESCAPE '\\' OR ma.album_artist ILIKE :kw_0_0 ESCAPE '\\')");
        assertThat(sql).contains("SELECT mt.article_id FROM content.music_track mt");
        assertThat(sql).contains("WHERE (mt.artist ILIKE :kw_0_0 ESCAPE '\\' OR mt.title ILIKE :kw_0_0 ESCAPE '\\')");
        assertThat(sql).contains("SELECT ga.article_id FROM content.game_article ga");
        assertThat(sql).contains("WHERE (ga.developer ILIKE :kw_0_0 ESCAPE '\\' OR ga.engine ILIKE :kw_0_0 ESCAPE '\\')");
        assertThat(sql).doesNotContain("canonicalTag_");

        assertThat(params.getValue("exactTitleLower")).isEqualTo("pony_100%\\art");
        assertThat(params.getValue("prefixTitlePattern")).isEqualTo("pony\\_100\\%\\\\art%");
        assertThat(params.getValue("phrasePattern")).isEqualTo("%pony\\_100\\%\\\\art%");
        assertThat(params.getValue("kw_0_0")).isEqualTo("%pony\\_100\\%\\\\art%");
        assertThat(params.hasValue("canonicalTag_0")).isFalse();
    }

    @Test
    void buildRelevanceScoreExpressionExpandsSynonymsAndIncludesCanonicalTagBranch() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        EquivalenceGroup twilightGroup = new EquivalenceGroup(42L, List.of("Twilight Sparkle", "紫悦"));
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of(
                "twilight sparkle", twilightGroup,
                "紫悦", twilightGroup
        ));

        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, "Twilight Sparkle");
        MapSqlParameterSource params = new MapSqlParameterSource();

        String sql = plan.buildRelevanceScoreExpression(params);

        assertThat(sql).containsOnlyOnce("a.id = ANY(ARRAY(");
        assertThat(sql).doesNotContainIgnoringCase("EXISTS");
        assertThat(sql).contains("t.name ILIKE :kw_0_0 ESCAPE '\\' OR t.name ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(sql).contains("cr.credited_name ILIKE :kw_0_0 ESCAPE '\\' OR cr.credited_name ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(sql).contains("ma.album_title ILIKE :kw_0_0 ESCAPE '\\' OR ma.album_artist ILIKE :kw_0_0 ESCAPE '\\'"
                + " OR ma.album_title ILIKE :kw_0_1 ESCAPE '\\' OR ma.album_artist ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(sql).contains("mt.artist ILIKE :kw_0_0 ESCAPE '\\' OR mt.title ILIKE :kw_0_0 ESCAPE '\\'"
                + " OR mt.artist ILIKE :kw_0_1 ESCAPE '\\' OR mt.title ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(sql).contains("ga.developer ILIKE :kw_0_0 ESCAPE '\\' OR ga.engine ILIKE :kw_0_0 ESCAPE '\\'"
                + " OR ga.developer ILIKE :kw_0_1 ESCAPE '\\' OR ga.engine ILIKE :kw_0_1 ESCAPE '\\'");
        assertThat(sql).contains("UNION SELECT at.article_id FROM content.article_tag at WHERE at.tag_id IN (:canonicalTag_0)");

        assertThat(params.getValue("kw_0_0")).isEqualTo("%Twilight Sparkle%");
        assertThat(params.getValue("kw_0_1")).isEqualTo("%紫悦%");
        assertThat(params.getValue("canonicalTag_0")).isEqualTo(42L);
    }

    @Test
    void buildRelevanceScoreExpressionAggregatesMultiTokenAndCanonicalTagsWithMatchPredicateParity() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        EquivalenceGroup ponyGroup = new EquivalenceGroup(7L, List.of("MLP", "小马"));
        EquivalenceGroup musicGroup = new EquivalenceGroup(88L, List.of("OST", "原声"));
        TagSynonymMemoryCache cache = mockCache(jdbc, Map.of(
                "mlp", ponyGroup,
                "小马", ponyGroup,
                "ost", musicGroup,
                "原声", musicGroup
        ));

        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, cache, "MLP remix OST");
        MapSqlParameterSource scoreParams = new MapSqlParameterSource();
        MapSqlParameterSource matchParams = new MapSqlParameterSource();

        String scoreSql = plan.buildRelevanceScoreExpression(scoreParams);
        plan.buildMatchPredicate(matchParams);

        assertThat(scoreSql).containsOnlyOnce("a.id = ANY(ARRAY(");
        assertThat(scoreSql).doesNotContainIgnoringCase("EXISTS");
        assertThat(scoreSql).contains(
                "t.name ILIKE :kw_0_0 ESCAPE '\\' OR t.name ILIKE :kw_0_1 ESCAPE '\\'"
                        + " OR t.name ILIKE :kw_1_0 ESCAPE '\\'"
                        + " OR t.name ILIKE :kw_2_0 ESCAPE '\\' OR t.name ILIKE :kw_2_1 ESCAPE '\\'");
        assertThat(scoreSql).contains(
                "cr.credited_name ILIKE :kw_0_0 ESCAPE '\\' OR cr.credited_name ILIKE :kw_0_1 ESCAPE '\\'"
                        + " OR cr.credited_name ILIKE :kw_1_0 ESCAPE '\\'"
                        + " OR cr.credited_name ILIKE :kw_2_0 ESCAPE '\\' OR cr.credited_name ILIKE :kw_2_1 ESCAPE '\\'");
        assertThat(scoreSql).contains(
                "UNION SELECT at.article_id FROM content.article_tag at WHERE at.tag_id IN (:canonicalTag_0, :canonicalTag_2)");
        assertThat(scoreSql).doesNotContain("canonicalTag_1");

        for (Map.Entry<String, Object> entry : scoreParams.getValues().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("kw_") || key.startsWith("canonicalTag_")) {
                assertThat(matchParams.getValue(key)).isEqualTo(entry.getValue());
            }
        }
        assertThat(scoreParams.getValue("canonicalTag_0")).isEqualTo(7L);
        assertThat(scoreParams.hasValue("canonicalTag_1")).isFalse();
        assertThat(scoreParams.getValue("canonicalTag_2")).isEqualTo(88L);
    }

    private static TagSynonymMemoryCache mockCache(
            NamedParameterJdbcTemplate jdbc,
            Map<String, EquivalenceGroup> groups
    ) {
        TagSynonymMemoryCache cache = mock(TagSynonymMemoryCache.class);
        when(cache.equivalenceGroups(jdbc)).thenReturn(groups);
        return cache;
    }
}
