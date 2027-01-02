package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.content.adapter.out.persistence.TagSynonymMemoryCache.EquivalenceGroup;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 作品关系型兜底检索的关键词分词、标签同义词扩展与分层相关性评分 SQL 构建器。
 *
 * <p>核心职责：</p>
 * <ol>
 *   <li>支持多词空格切分与 1~3 词连续英文短语保留（如 {@code Twilight Sparkle} 不被切碎）；</li>
 *   <li>通过 {@link TagSynonymMemoryCache} 内存等价类词典零重复查询完成双向同义词扩展；</li>
 *   <li>为搜索结果页与输入中途联想提供不同复杂度的匹配谓词（联想仅检索标题、标签与创作者元数据，避免扫描长篇章节正文）。</li>
 * </ol>
 */
final class SearchKeywordPlan {
    private static final int MAX_TOKENS = 6;
    private static final int MAX_SYNONYMS_PER_TOKEN = 12;

    private final String rawQuery;
    private final List<TokenGroup> groups;

    private SearchKeywordPlan(String rawQuery, List<TokenGroup> groups) {
        this.rawQuery = rawQuery;
        this.groups = groups;
    }

    static SearchKeywordPlan build(
            NamedParameterJdbcTemplate jdbc,
            TagSynonymMemoryCache synonymCache,
            String rawKeyword
    ) {
        String trimmed = rawKeyword == null ? "" : rawKeyword.trim();
        if (trimmed.isEmpty()) {
            return new SearchKeywordPlan("", List.of());
        }
        String[] rawParts = trimmed.split("\\s+");
        List<String> words = new ArrayList<>(Math.min(rawParts.length, 10));
        for (String part : rawParts) {
            String clean = part.trim();
            if (!clean.isEmpty()) {
                words.add(clean);
                if (words.size() >= 10) break;
            }
        }

        Map<String, EquivalenceGroup> synonymsByNormalized = synonymCache.equivalenceGroups(jdbc);

        LinkedHashSet<String> selectedUnits = new LinkedHashSet<>();
        int cursor = 0;
        while (cursor < words.size() && selectedUnits.size() < MAX_TOKENS) {
            String matchedPhrase = null;
            int matchedSpan = 1;
            for (int span = Math.min(3, words.size() - cursor); span >= 2; span--) {
                String phrase = String.join(" ", words.subList(cursor, cursor + span));
                if (synonymsByNormalized.containsKey(phrase.toLowerCase(Locale.ROOT))) {
                    matchedPhrase = phrase;
                    matchedSpan = span;
                    break;
                }
            }
            selectedUnits.add(matchedPhrase != null ? matchedPhrase : words.get(cursor));
            cursor += matchedSpan;
        }

        List<TokenGroup> built = new ArrayList<>(selectedUnits.size());
        for (String token : selectedUnits) {
            String normalized = token.toLowerCase(Locale.ROOT);
            EquivalenceGroup group = synonymsByNormalized.get(normalized);
            LinkedHashSet<String> terms = new LinkedHashSet<>();
            terms.add(token);
            Long canonicalTagId = null;
            if (group != null) {
                canonicalTagId = group.canonicalTagId();
                for (String term : group.terms()) {
                    if (terms.size() >= MAX_SYNONYMS_PER_TOKEN) break;
                    terms.add(term);
                }
            }
            built.add(new TokenGroup(token, canonicalTagId, List.copyOf(terms)));
        }
        return new SearchKeywordPlan(trimmed, List.copyOf(built));
    }

    boolean isEmpty() {
        return groups.isEmpty();
    }

    /**
     * 生成完整检索的所有词项交集谓词（覆盖正文、章节、标签及跨品类创作者元数据）。
     */
    String buildMatchPredicate(MapSqlParameterSource parameters) {
        if (groups.isEmpty()) return "TRUE";
        List<String> tokenClauses = new ArrayList<>(groups.size());
        for (int index = 0; index < groups.size(); index++) {
            tokenClauses.add(buildSingleTokenMatch(index, groups.get(index), parameters));
        }
        return String.join("\n AND ", tokenClauses);
    }

    /**
     * 生成按键联想专用的轻量级匹配谓词（仅检索标题、标签与制作人员署名，不扫描长篇小说章节正文）。
     */
    String buildSuggestionMatchPredicate(MapSqlParameterSource parameters) {
        if (groups.isEmpty()) return "TRUE";
        List<String> tokenClauses = new ArrayList<>(groups.size());
        for (int index = 0; index < groups.size(); index++) {
            TokenGroup group = groups.get(index);
            List<String> titleOrs = new ArrayList<>(group.terms().size());
            List<String> tagOrs = new ArrayList<>(group.terms().size());
            List<String> creditOrs = new ArrayList<>(group.terms().size());
            for (int termIndex = 0; termIndex < group.terms().size(); termIndex++) {
                String term = group.terms().get(termIndex);
                String likeParam = "kw_" + index + "_" + termIndex;
                parameters.addValue(likeParam, "%" + SqlLikePatterns.escape(term) + "%");
                titleOrs.add("matched.title ILIKE :" + likeParam + " ESCAPE '\\'");
                tagOrs.add("t.name ILIKE :" + likeParam + " ESCAPE '\\'");
                creditOrs.add("cr.credited_name ILIKE :" + likeParam + " ESCAPE '\\'");
            }
            StringBuilder union = new StringBuilder();
            union.append("""
                    a.id IN (
                        SELECT matched.id FROM content.article matched
                        WHERE matched.status = 'PUBLISHED' AND matched.visibility = 'PUBLIC' AND matched.deleted_at IS NULL
                          AND (%s)
                        UNION
                        SELECT at.article_id FROM content.article_tag at
                        JOIN content.tag t ON t.id = at.tag_id
                        WHERE (%s)
                        UNION
                        SELECT cr.article_id FROM content.article_credit cr
                        WHERE (%s)
                    """.formatted(
                    String.join(" OR ", titleOrs),
                    String.join(" OR ", tagOrs),
                    String.join(" OR ", creditOrs)
            ));
            if (group.canonicalTagId() != null) {
                String canonicalParam = "canonicalTag_" + index;
                parameters.addValue(canonicalParam, group.canonicalTagId());
                union.append(" UNION SELECT at.article_id FROM content.article_tag at WHERE at.tag_id = :")
                        .append(canonicalParam);
            }
            union.append(")");
            tokenClauses.add(union.toString());
        }
        return String.join("\n AND ", tokenClauses);
    }

    /**
     * 生成按键联想专用的轻量级标题相关性排序得分（零额外子查询开销）。
     */
    String buildSuggestionScoreExpression(MapSqlParameterSource parameters) {
        if (groups.isEmpty()) return "0";
        parameters.addValue("exactTitleLower", rawQuery.toLowerCase(Locale.ROOT));
        parameters.addValue("prefixTitlePattern", SqlLikePatterns.escape(rawQuery) + "%");
        parameters.addValue("phrasePattern", "%" + SqlLikePatterns.escape(rawQuery) + "%");
        return """
                CASE
                    WHEN lower(a.title) = :exactTitleLower THEN 500
                    WHEN a.title ILIKE :prefixTitlePattern ESCAPE '\\' THEN 400
                    WHEN a.title ILIKE :phrasePattern ESCAPE '\\' THEN 300
                    ELSE 100
                END
                """;
    }

    /**
     * 生成分层相关性得分表达式（0~500），同层内保持按发布时间或点赞数稳定排序。
     */
    String buildRelevanceScoreExpression(MapSqlParameterSource parameters) {
        if (groups.isEmpty()) return "0";
        parameters.addValue("exactTitleLower", rawQuery.toLowerCase(Locale.ROOT));
        parameters.addValue("prefixTitlePattern", SqlLikePatterns.escape(rawQuery) + "%");
        parameters.addValue("phrasePattern", "%" + SqlLikePatterns.escape(rawQuery) + "%");

        List<String> allTitleMatches = new ArrayList<>(groups.size());
        List<String> allSummaryMatches = new ArrayList<>(groups.size());

        for (int index = 0; index < groups.size(); index++) {
            TokenGroup group = groups.get(index);
            List<String> titleOrs = new ArrayList<>(group.terms().size());
            List<String> summaryOrs = new ArrayList<>(group.terms().size());
            for (int termIndex = 0; termIndex < group.terms().size(); termIndex++) {
                String paramName = "kw_" + index + "_" + termIndex;
                parameters.addValue(paramName, "%" + SqlLikePatterns.escape(group.terms().get(termIndex)) + "%");
                titleOrs.add("a.title ILIKE :" + paramName + " ESCAPE '\\'");
                summaryOrs.add("COALESCE(a.summary, '') ILIKE :" + paramName + " ESCAPE '\\'");
            }
            allTitleMatches.add("(" + String.join(" OR ", titleOrs) + ")");
            allSummaryMatches.add("(" + String.join(" OR ", summaryOrs) + ")");
        }

        String titleAllExpr = String.join(" AND ", allTitleMatches);
        String metadataAnyExpr = buildMetadataCheckForScore(parameters);
        String summaryAllExpr = String.join(" AND ", allSummaryMatches);

        return """
                CASE
                    WHEN lower(a.title) = :exactTitleLower THEN 500
                    WHEN a.title ILIKE :prefixTitlePattern ESCAPE '\\' THEN 400
                    WHEN a.title ILIKE :phrasePattern ESCAPE '\\' OR (%s) THEN 300
                    WHEN (%s) THEN 200
                    WHEN (%s) THEN 100
                    ELSE 0
                END
                """.formatted(titleAllExpr, metadataAnyExpr, summaryAllExpr);
    }

    private static String buildSingleTokenMatch(int tokenIndex, TokenGroup group, MapSqlParameterSource parameters) {
        List<String> articleTextOrs = new ArrayList<>();
        List<String> chapterTextOrs = new ArrayList<>();
        List<String> tagOrs = new ArrayList<>();
        List<String> creditOrs = new ArrayList<>();
        List<String> trackOrs = new ArrayList<>();
        List<String> albumOrs = new ArrayList<>();
        List<String> gameOrs = new ArrayList<>();

        for (int termIndex = 0; termIndex < group.terms().size(); termIndex++) {
            String term = group.terms().get(termIndex);
            String likeParam = "kw_" + tokenIndex + "_" + termIndex;
            String tsParam = "ts_" + tokenIndex + "_" + termIndex;
            parameters.addValue(likeParam, "%" + SqlLikePatterns.escape(term) + "%");
            parameters.addValue(tsParam, term);

            articleTextOrs.add("matched.search_vector @@ websearch_to_tsquery('simple', :" + tsParam + ")");
            articleTextOrs.add("matched.search_text ILIKE :" + likeParam + " ESCAPE '\\'");
            articleTextOrs.add("matched.title ILIKE :" + likeParam + " ESCAPE '\\'");
            chapterTextOrs.add("chapter.search_text ILIKE :" + likeParam + " ESCAPE '\\'");
            tagOrs.add("t.name ILIKE :" + likeParam + " ESCAPE '\\'");
            creditOrs.add("cr.credited_name ILIKE :" + likeParam + " ESCAPE '\\'");
            trackOrs.add("mt.artist ILIKE :" + likeParam + " ESCAPE '\\' OR mt.title ILIKE :" + likeParam + " ESCAPE '\\'");
            albumOrs.add("ma.album_title ILIKE :" + likeParam + " ESCAPE '\\' OR ma.album_artist ILIKE :" + likeParam + " ESCAPE '\\'");
            gameOrs.add("ga.developer ILIKE :" + likeParam + " ESCAPE '\\' OR ga.engine ILIKE :" + likeParam + " ESCAPE '\\'");
        }

        StringBuilder union = new StringBuilder();
        union.append("""
                a.id IN (
                    SELECT matched.id FROM content.article matched
                    WHERE matched.status = 'PUBLISHED' AND matched.visibility = 'PUBLIC' AND matched.deleted_at IS NULL
                      AND (%s)
                    UNION
                    SELECT chapter.article_id FROM content.literature_chapter chapter
                    WHERE (%s)
                    UNION
                    SELECT at.article_id FROM content.article_tag at
                    JOIN content.tag t ON t.id = at.tag_id
                    WHERE (%s)
                    UNION
                    SELECT cr.article_id FROM content.article_credit cr
                    WHERE (%s)
                    UNION
                    SELECT mt.article_id FROM content.music_track mt
                    WHERE (%s)
                    UNION
                    SELECT ma.article_id FROM content.music_article ma
                    WHERE (%s)
                    UNION
                    SELECT ga.article_id FROM content.game_article ga
                    WHERE (%s)
                """.formatted(
                String.join(" OR ", articleTextOrs),
                String.join(" OR ", chapterTextOrs),
                String.join(" OR ", tagOrs),
                String.join(" OR ", creditOrs),
                String.join(" OR ", trackOrs),
                String.join(" OR ", albumOrs),
                String.join(" OR ", gameOrs)
        ));

        if (group.canonicalTagId() != null) {
            String canonicalParam = "canonicalTag_" + tokenIndex;
            parameters.addValue(canonicalParam, group.canonicalTagId());
            union.append(" UNION SELECT at.article_id FROM content.article_tag at WHERE at.tag_id = :").append(canonicalParam);
        }
        union.append(")");
        return union.toString();
    }

    private String buildMetadataCheckForScore(MapSqlParameterSource parameters) {
        List<String> tagLikes = new ArrayList<>();
        List<String> creditLikes = new ArrayList<>();
        List<String> albumLikes = new ArrayList<>();
        List<String> trackLikes = new ArrayList<>();
        List<String> gameLikes = new ArrayList<>();
        List<String> canonicalTagParams = new ArrayList<>();

        for (int tokenIndex = 0; tokenIndex < groups.size(); tokenIndex++) {
            TokenGroup group = groups.get(tokenIndex);
            for (int termIndex = 0; termIndex < group.terms().size(); termIndex++) {
                String likeParam = "kw_" + tokenIndex + "_" + termIndex;
                tagLikes.add("t.name ILIKE :" + likeParam + " ESCAPE '\\'");
                creditLikes.add("cr.credited_name ILIKE :" + likeParam + " ESCAPE '\\'");
                albumLikes.add("ma.album_title ILIKE :" + likeParam + " ESCAPE '\\' OR ma.album_artist ILIKE :" + likeParam + " ESCAPE '\\'");
                trackLikes.add("mt.artist ILIKE :" + likeParam + " ESCAPE '\\' OR mt.title ILIKE :" + likeParam + " ESCAPE '\\'");
                gameLikes.add("ga.developer ILIKE :" + likeParam + " ESCAPE '\\' OR ga.engine ILIKE :" + likeParam + " ESCAPE '\\'");
            }
            if (group.canonicalTagId() != null) {
                String canonicalParam = "canonicalTag_" + tokenIndex;
                parameters.addValue(canonicalParam, group.canonicalTagId());
                canonicalTagParams.add(":" + canonicalParam);
            }
        }

        StringBuilder union = new StringBuilder();
        union.append("""
                a.id = ANY(ARRAY(
                    SELECT at.article_id FROM content.article_tag at
                    JOIN content.tag t ON t.id = at.tag_id
                    WHERE (%s)
                    UNION
                    SELECT cr.article_id FROM content.article_credit cr
                    WHERE (%s)
                    UNION
                    SELECT ma.article_id FROM content.music_article ma
                    WHERE (%s)
                    UNION
                    SELECT mt.article_id FROM content.music_track mt
                    WHERE (%s)
                    UNION
                    SELECT ga.article_id FROM content.game_article ga
                    WHERE (%s)
                """.formatted(
                String.join(" OR ", tagLikes),
                String.join(" OR ", creditLikes),
                String.join(" OR ", albumLikes),
                String.join(" OR ", trackLikes),
                String.join(" OR ", gameLikes)
        ));
        if (!canonicalTagParams.isEmpty()) {
            union.append(" UNION SELECT at.article_id FROM content.article_tag at WHERE at.tag_id IN (")
                    .append(String.join(", ", canonicalTagParams))
                    .append(")");
        }
        union.append("))");
        return union.toString();
    }

    record TokenGroup(String rawToken, Long canonicalTagId, List<String> terms) {
    }
}
