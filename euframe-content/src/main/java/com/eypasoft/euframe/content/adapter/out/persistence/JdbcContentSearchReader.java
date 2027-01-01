package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;
import com.eypasoft.euframe.content.api.query.ContentSearchPublishedWithin;
import com.eypasoft.euframe.content.api.query.ContentSearchSort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 基于 PostgreSQL 的作品检索与卡片批量回填适配器。
 *
 * <p>同时承担双重职责：</p>
 * <ol>
 *   <li>当 Meilisearch 在线时，按外部引擎给出的有序作品 ID 单次批量回填卡片并做最终可见性/内容分级复核；</li>
 *   <li>当本地开发、CI 或 Meilisearch 处于熔断冷却窗口时，基于内存同义词词典提供多词交集、跨元数据召回与单遍物化分页统计的关系型兜底。</li>
 * </ol>
 */
@Repository
public class JdbcContentSearchReader implements ContentSearchReader {

    /** 综合搜索分组展示的全部作品品类。 */
    private static final List<ArticleType> OVERVIEW_TYPES = List.of(ArticleType.values());
    /** 热门标签聚合单路候选作品上限：先按近期热度与最新发布走索引截断，避免全语料五表扫描。 */
    private static final int TRENDING_TAG_CANDIDATE_LIMIT = 1000;

    private static final String SEARCH_SELECT = """
                SELECT a.id, a.author_id, a.title, a.summary, a.article_type, a.status, a.content_rating,
                       a.created_at, a.updated_at, a.published_at,
                       COALESCE(s.view_count, 0) AS view_count,
                       COALESCE(s.like_count, 0) AS like_count,
                       COALESCE(s.comment_count, 0) AS comment_count,
                       COALESCE(s.favorite_count, 0) AS favorite_count,
                       video.duration_ms AS video_duration_ms,
                       COALESCE(music.artist, album.album_artist) AS music_artist,
                       album.album_title, music.duration_ms AS music_duration_ms,
                       literature.word_count, literature.reading_minutes, gallery_article.layout_style, game.engine,
                       COALESCE(a.cover_asset_id,
                           CASE a.article_type
                               WHEN 'VIDEO' THEN video.poster_asset_id
                               WHEN 'MUSIC' THEN music.cover_asset_id
                               WHEN 'GALLERY' THEN COALESCE(gallery.thumbnail_asset_id, gallery.image_asset_id)
                               ELSE NULL
                           END
                       ) AS effective_cover_asset_id,
                       COALESCE(tags.names, ARRAY[]::VARCHAR[]) AS tags
                FROM content.article a
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                LEFT JOIN LATERAL (
                    SELECT poster_asset_id, duration_ms FROM content.video_episode
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) video ON TRUE
                LEFT JOIN LATERAL (
                    SELECT cover_asset_id, artist, duration_ms FROM content.music_track
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) music ON TRUE
                LEFT JOIN LATERAL (
                    SELECT thumbnail_asset_id, image_asset_id FROM content.gallery_image
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) gallery ON TRUE
                LEFT JOIN content.music_article album ON album.article_id = a.id
                LEFT JOIN content.literature_article literature ON literature.article_id = a.id
                LEFT JOIN content.gallery_article gallery_article ON gallery_article.article_id = a.id
                LEFT JOIN content.game_article game ON game.article_id = a.id
                LEFT JOIN LATERAL (
                    SELECT array_agg(t.name ORDER BY at.position, t.id) AS names
                    FROM content.article_tag at JOIN content.tag t ON t.id = at.tag_id
                    WHERE at.article_id = a.id
                ) tags ON TRUE
                """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ContentAccessPolicy access;
    private final TagSynonymMemoryCache synonymCache;

    public JdbcContentSearchReader(NamedParameterJdbcTemplate jdbc, ContentAccessPolicy access) {
        this(jdbc, access, new TagSynonymMemoryCache());
    }

    @Autowired
    public JdbcContentSearchReader(
            NamedParameterJdbcTemplate jdbc,
            ContentAccessPolicy access,
            TagSynonymMemoryCache synonymCache
    ) {
        this.jdbc = jdbc;
        this.access = access;
        this.synonymCache = synonymCache;
    }

    /**
     * 按外部检索引擎给出的有序作品 ID 列表单次批量回填卡片，并按当前查看者分级与启用分区复核可见性。
     */
    public List<SearchRow> hydrateByIds(List<Long> orderedIds, ContentRating viewerRating) {
        if (orderedIds == null || orderedIds.isEmpty()) return List.of();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("articleIds", orderedIds)
                .addValue("viewerRatings", ratingNames(viewerRating));
        String predicate = "a.id IN (:articleIds) AND " + ContentVisibilitySql.VISIBLE_TO_VIEWER
                + ContentVisibilitySql.enabledTypes(access, parameters);
        List<SearchRow> loaded = enrichGames(jdbc.query(cardSelect() + " WHERE " + predicate, parameters, this::mapRow));
        if (loaded.isEmpty()) return List.of();
        Map<Long, SearchRow> byId = new LinkedHashMap<>(loaded.size());
        for (SearchRow row : loaded) {
            byId.put(row.id(), row);
        }
        List<SearchRow> ordered = new ArrayList<>(loaded.size());
        for (Long id : orderedIds) {
            SearchRow matched = byId.get(id);
            if (matched != null) ordered.add(matched);
        }
        return List.copyOf(ordered);
    }

    /**
     * 解析标签筛选参数对应的规范标签 ID（若该标签是同义词则自动归并至目标规范标签）。
     */
    public Optional<Long> resolveCanonicalTagId(String normalizedTag) {
        if (normalizedTag == null || normalizedTag.isBlank()) return Optional.empty();
        String key = normalizedTag.trim().toLowerCase(Locale.ROOT);
        return Optional.ofNullable(resolveCanonicalTagIds(List.of(key)).get(key));
    }

    /**
     * 批量解析多个规范化标签名对应的规范标签 ID（同义词自动归并至目标规范标签）。
     */
    public Map<String, Long> resolveCanonicalTagIds(Collection<String> normalizedTags) {
        if (normalizedTags == null || normalizedTags.isEmpty()) return Map.of();
        List<String> distinct = normalizedTags.stream()
                .filter(Objects::nonNull)
                .map(tag -> tag.trim().toLowerCase(Locale.ROOT))
                .filter(tag -> !tag.isBlank())
                .distinct()
                .toList();
        if (distinct.isEmpty()) return Map.of();
        Map<String, Long> resolved = new LinkedHashMap<>();
        jdbc.query("""
                SELECT tag.normalized_name, COALESCE(alias.canonical_tag_id, tag.id) AS canonical_id
                FROM content.tag tag
                LEFT JOIN content.tag_alias alias ON alias.tag_id = tag.id
                WHERE tag.normalized_name IN (:tags)
                """, new MapSqlParameterSource("tags", distinct), rs -> {
            resolved.put(rs.getString("normalized_name"), rs.getLong("canonical_id"));
        });
        return Map.copyOf(resolved);
    }

    /**
     * 已解析的标签筛选条件：保留规范标签 ID 的确定性迭代顺序，供关系型兜底与 Meilisearch 主检索共享。
     */
    public record ResolvedTagFilter(Set<Long> includeTagIds, Set<Long> excludeTagIds) {
        public ResolvedTagFilter {
            includeTagIds = includeTagIds == null || includeTagIds.isEmpty()
                    ? Set.of()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(includeTagIds));
            excludeTagIds = excludeTagIds == null || excludeTagIds.isEmpty()
                    ? Set.of()
                    : Collections.unmodifiableSet(new LinkedHashSet<>(excludeTagIds));
        }
    }

    /**
     * 将包含标签与排除标签批量解析为规范标签 ID 集合，并执行缺失包含标签短路与同义词冲突检测。
     *
     * <p>当两组输入均为空时直接返回空的 {@link ResolvedTagFilter} 且不访问数据库；
     * 若任一包含标签无法解析或包含/排除归并后存在交集，则返回 {@link Optional#empty()}；
     * 未知的排除标签会被忽略。</p>
     */
    public Optional<ResolvedTagFilter> resolveTagFilter(Collection<String> includeTags, Collection<String> excludeTags) {
        Set<String> normalizedIncludes = normalizeFilterTags(includeTags);
        Set<String> normalizedExcludes = normalizeFilterTags(excludeTags);
        if (normalizedIncludes.isEmpty() && normalizedExcludes.isEmpty()) {
            return Optional.of(new ResolvedTagFilter(Set.of(), Set.of()));
        }
        Set<String> allTags = new LinkedHashSet<>(normalizedIncludes);
        allTags.addAll(normalizedExcludes);
        Map<String, Long> resolvedTags = resolveCanonicalTagIds(allTags);
        Set<Long> includeTagIds = new LinkedHashSet<>();
        for (String includeTag : normalizedIncludes) {
            Long canonicalId = resolvedTags.get(includeTag);
            if (canonicalId == null) {
                return Optional.empty();
            }
            includeTagIds.add(canonicalId);
        }
        Set<Long> excludeTagIds = new LinkedHashSet<>();
        for (String excludeTag : normalizedExcludes) {
            Long canonicalId = resolvedTags.get(excludeTag);
            if (canonicalId != null) {
                excludeTagIds.add(canonicalId);
            }
        }
        if (!Collections.disjoint(includeTagIds, excludeTagIds)) {
            return Optional.empty();
        }
        return Optional.of(new ResolvedTagFilter(includeTagIds, excludeTagIds));
    }

    private static Set<String> normalizeFilterTags(Collection<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) return Set.of();
        Set<String> normalized = new LinkedHashSet<>();
        for (String tag : rawTags) {
            if (tag == null) continue;
            String trimmed = tag.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                normalized.add(trimmed);
            }
        }
        return normalized;
    }

    @Override
    public Map<ArticleType, PageResult<SearchRow>> overview(String keyword, int size, ContentRating viewerRating) {
        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, synonymCache, keyword);
        if (plan.isEmpty()) return Map.of();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", size)
                .addValue("overviewTypes", OVERVIEW_TYPES.stream().map(ArticleType::name).toList());
        String matchPredicate = ContentVisibilitySql.VISIBLE_TO_VIEWER + " AND " + plan.buildMatchPredicate(parameters);
        String relevanceExpr = plan.buildRelevanceScoreExpression(parameters);
        String ranked = """
                WITH matched AS MATERIALIZED (
                    SELECT a.id, a.article_type, COALESCE(s.like_count, 0) AS likes,
                           (%s) AS relevance
                    FROM content.article a LEFT JOIN content.article_stat s ON s.article_id = a.id
                    WHERE %s%s
                    AND a.article_type IN (:overviewTypes)
                ), totals AS (SELECT article_type, count(*) AS total FROM matched GROUP BY article_type),
                selected AS MATERIALIZED (
                    SELECT top.id, totals.total, top.likes, top.relevance FROM totals CROSS JOIN LATERAL (
                        SELECT id, likes, relevance FROM matched WHERE article_type = totals.article_type
                        ORDER BY relevance DESC, likes DESC, id DESC LIMIT :limit
                    ) top
                )
                """.formatted(relevanceExpr, matchPredicate, ContentVisibilitySql.enabledTypes(access, parameters));
        String cards = selectedCardSelect().replace("SELECT a.id,", "SELECT selected.total, a.id,");
        var rows = jdbc.query(ranked + cards + " ORDER BY a.article_type, selected.relevance DESC, selected.likes DESC, a.id DESC",
                parameters, (row, index) -> new CountedRow(mapRow(row, index), row.getLong("total")));
        var result = new EnumMap<ArticleType, PageResult<SearchRow>>(ArticleType.class);
        for (ArticleType type : OVERVIEW_TYPES) {
            var selected = rows.stream().filter(row -> row.item().type() == type).toList();
            List<SearchRow> pageItems = selected.stream().map(CountedRow::item).toList();
            if (type == ArticleType.GAME) pageItems = enrichGames(pageItems);
            result.put(type, PageResult.of(pageItems,
                    new PageWindow(0, size), selected.isEmpty() ? 0 : selected.getFirst().total()));
        }
        return Map.copyOf(result);
    }

    private record CountedRow(SearchRow item, long total) {
    }

    @Override
    public List<String> suggestions(String keyword, int size, ContentRating viewerRating) {
        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, synonymCache, keyword);
        if (plan.isEmpty()) return List.of();
        int fetchLimit = Math.min(Math.max(size * 2, size), 30);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", fetchLimit);
        String matchPredicate = ContentVisibilitySql.VISIBLE_TO_VIEWER + " AND " + plan.buildSuggestionMatchPredicate(parameters);
        String relevanceExpr = plan.buildSuggestionScoreExpression(parameters);
        List<String> rawTitles = jdbc.queryForList("""
                SELECT a.title
                FROM content.article a
                WHERE %s%s
                ORDER BY (%s) DESC, a.published_at DESC, a.id DESC
                LIMIT :limit
                """.formatted(matchPredicate, ContentVisibilitySql.enabledTypes(access, parameters), relevanceExpr),
                parameters, String.class);
        LinkedHashSet<String> deduplicated = new LinkedHashSet<>();
        for (String title : rawTitles) {
            if (title != null && !title.isBlank()) {
                deduplicated.add(title);
                if (deduplicated.size() >= size) break;
            }
        }
        return List.copyOf(deduplicated);
    }

    @Override
    public List<TrendingTagRow> trendingTags(int limit, ContentRating viewerRating) {
        if (limit <= 0) return List.of();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("candidateLimit", TRENDING_TAG_CANDIDATE_LIMIT)
                .addValue("limit", Math.min(limit, 20));
        String visibility = ContentVisibilitySql.VISIBLE_TO_VIEWER
                + ContentVisibilitySql.enabledTypes(access, parameters);
        String sql = """
                WITH candidate_ids AS (
                    (
                        SELECT a.id
                        FROM content.article_trending_score ts
                        JOIN content.article a ON a.id = ts.article_id
                        WHERE ts.has_recent_views = TRUE
                          AND %s
                        ORDER BY ts.recent_trending_score DESC, ts.article_id DESC
                        LIMIT :candidateLimit
                    )
                    UNION
                    (
                        SELECT a.id
                        FROM content.article a
                        WHERE %s
                        ORDER BY a.published_at DESC, a.id DESC
                        LIMIT :candidateLimit
                    )
                ),
                scored_articles AS (
                    SELECT c.id AS article_id,
                           CASE
                               WHEN ts.has_recent_views THEN GREATEST(ts.recent_trending_score, 0::float8) + 1.0
                               ELSE 1.0 + ln((1 + %s)::float8) * 0.25
                           END AS article_score
                    FROM candidate_ids c
                    LEFT JOIN content.article_trending_score ts ON ts.article_id = c.id
                    LEFT JOIN content.article_stat s ON s.article_id = c.id
                ),
                top_tags AS (
                    SELECT at.tag_id,
                           COUNT(*) AS article_count,
                           COALESCE(SUM(sa.article_score), 0::float8) AS trend_score
                    FROM scored_articles sa
                    JOIN content.article_tag at ON at.article_id = sa.article_id
                    GROUP BY at.tag_id
                    ORDER BY trend_score DESC, article_count DESC, at.tag_id ASC
                    LIMIT :limit
                )
                SELECT t.id AS tag_id,
                       t.name AS tag_name,
                       top_tags.article_count,
                       top_tags.trend_score
                FROM top_tags
                JOIN content.tag t ON t.id = top_tags.tag_id
                ORDER BY top_tags.trend_score DESC, top_tags.article_count DESC, t.id ASC
                """.formatted(visibility, visibility, ContentEngagementSql.ENGAGEMENT);
        return jdbc.query(sql, parameters, (rs, rowNum) -> new TrendingTagRow(
                rs.getLong("tag_id"),
                rs.getString("tag_name"),
                rs.getLong("article_count"),
                rs.getDouble("trend_score")
        ));
    }

    @Override
    public PageResult<SearchRow> search(String keyword, ArticleType type, PageWindow pageable, boolean popularFirst, ContentRating viewerRating) {
        ContentSearchCriteria criteria = new ContentSearchCriteria(
                keyword,
                type,
                popularFirst ? ContentSearchSort.POPULAR : ContentSearchSort.RELEVANCE,
                ContentSearchPublishedWithin.ALL,
                List.of(),
                List.of()
        );
        return searchPage(criteria, pageable, viewerRating, popularFirst);
    }

    @Override
    public PageResult<SearchRow> search(ContentSearchCriteria criteria, PageWindow pageable, ContentRating viewerRating) {
        if (criteria == null || criteria.isEmpty()) {
            return PageResult.empty(pageable.number(), pageable.size());
        }
        return searchPage(criteria, pageable, viewerRating, false);
    }

    @Override
    public PageResult<SearchRow> findByTag(String tag, String keyword, ArticleType type, PageWindow pageable, ContentRating viewerRating) {
        List<String> tags = (tag == null || tag.isBlank()) ? List.of() : List.of(tag.trim().toLowerCase(Locale.ROOT));
        ContentSearchSort sort = (keyword == null || keyword.isBlank()) ? ContentSearchSort.NEWEST : ContentSearchSort.RELEVANCE;
        ContentSearchCriteria criteria = new ContentSearchCriteria(
                keyword,
                type,
                sort,
                ContentSearchPublishedWithin.ALL,
                tags,
                List.of()
        );
        return searchPage(criteria, pageable, viewerRating, false);
    }

    private PageResult<SearchRow> searchPage(
            ContentSearchCriteria criteria,
            PageWindow pageable,
            ContentRating viewerRating,
            boolean legacyPopularIdTieBreaker
    ) {
        Optional<ResolvedTagFilter> resolvedTagFilter = resolveTagFilter(criteria.tags(), criteria.excludeTags());
        if (resolvedTagFilter.isEmpty()) {
            return PageResult.empty(pageable.number(), pageable.size());
        }
        Set<Long> includeTagIds = resolvedTagFilter.get().includeTagIds();
        Set<Long> excludeTagIds = resolvedTagFilter.get().excludeTagIds();

        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        SearchKeywordPlan plan = SearchKeywordPlan.build(jdbc, synonymCache, criteria.keyword());
        StringBuilder predicateBuilder = new StringBuilder(plan.isEmpty()
                ? ContentVisibilitySql.VISIBLE_TO_VIEWER
                : ContentVisibilitySql.VISIBLE_TO_VIEWER + " AND " + plan.buildMatchPredicate(parameters));
        predicateBuilder.append(ContentVisibilitySql.enabledTypes(access, parameters));

        int includeIndex = 0;
        for (Long tagId : includeTagIds) {
            String paramName = "includeTagId" + includeIndex++;
            parameters.addValue(paramName, tagId);
            predicateBuilder.append("""
                     AND EXISTS (
                        SELECT 1 FROM content.article_tag at_inc
                        WHERE at_inc.article_id = a.id AND at_inc.tag_id = :""").append(paramName).append("""

                     )
                    """);
        }
        if (!excludeTagIds.isEmpty()) {
            parameters.addValue("excludeTagIds", List.copyOf(excludeTagIds));
            predicateBuilder.append("""
                     AND NOT EXISTS (
                        SELECT 1 FROM content.article_tag at_exc
                        WHERE at_exc.article_id = a.id AND at_exc.tag_id IN (:excludeTagIds)
                     )
                    """);
        }
        Instant publishedAfter = criteria.publishedAfter(Instant.now());
        if (publishedAfter != null) {
            parameters.addValue("publishedAfter", OffsetDateTime.ofInstant(publishedAfter, ZoneOffset.UTC));
            predicateBuilder.append(" AND a.published_at >= :publishedAfter ");
        }

        String predicate = predicateBuilder.toString();
        String typePredicate = "";
        if (criteria.type() != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", criteria.type().name());
        }
        ContentSearchSort sort = criteria.sort();
        boolean useRelevance = sort == ContentSearchSort.RELEVANCE && !plan.isEmpty();
        String relevanceExpr = useRelevance ? plan.buildRelevanceScoreExpression(parameters) : "0";
        String matchedOrder = switch (sort) {
            case POPULAR -> legacyPopularIdTieBreaker
                    ? " ORDER BY m.likes DESC, m.id DESC "
                    : " ORDER BY m.likes DESC, m.published_at DESC NULLS LAST, m.id DESC ";
            case NEWEST -> " ORDER BY m.published_at DESC NULLS LAST, m.id DESC ";
            case RELEVANCE -> plan.isEmpty()
                    ? " ORDER BY m.published_at DESC NULLS LAST, m.id DESC "
                    : " ORDER BY m.relevance DESC, m.published_at DESC NULLS LAST, m.id DESC ";
        };
        // 单遍物化候选作品 ID 集合并同时求得总行数与当前页切片，消除原先列表与 COUNT(*) 的双倍表扫描
        String singlePassCte = """
                WITH matched AS MATERIALIZED (
                    SELECT a.id, a.published_at, COALESCE(s.like_count, 0) AS likes, (%s) AS relevance
                    FROM content.article a LEFT JOIN content.article_stat s ON s.article_id = a.id
                    WHERE %s%s
                ), total_count AS (
                    SELECT count(*) AS total FROM matched
                ), selected AS MATERIALIZED (
                    SELECT m.id, m.published_at, m.likes, m.relevance, total_count.total
                    FROM matched m CROSS JOIN total_count
                    %s
                    LIMIT :limit OFFSET :offset
                )
                """.formatted(relevanceExpr, predicate, typePredicate, matchedOrder);
        String selectedOrder = switch (sort) {
            case POPULAR -> legacyPopularIdTieBreaker
                    ? " ORDER BY selected.likes DESC, selected.id DESC "
                    : " ORDER BY selected.likes DESC, selected.published_at DESC NULLS LAST, selected.id DESC ";
            case NEWEST -> " ORDER BY selected.published_at DESC NULLS LAST, selected.id DESC ";
            case RELEVANCE -> plan.isEmpty()
                    ? " ORDER BY selected.published_at DESC NULLS LAST, selected.id DESC "
                    : " ORDER BY selected.relevance DESC, selected.published_at DESC NULLS LAST, selected.id DESC ";
        };
        String cards = selectedCardSelect().replace("SELECT a.id,", "SELECT selected.total, a.id,");
        List<CountedRow> countedRows = jdbc.query(singlePassCte + cards + selectedOrder, parameters,
                (row, index) -> new CountedRow(mapRow(row, index), row.getLong("total")));
        List<SearchRow> items = enrichGames(countedRows.stream().map(CountedRow::item).toList());
        long total;
        if (!countedRows.isEmpty()) {
            total = countedRows.getFirst().total();
        } else if (pageable.offset() == 0) {
            total = 0L;
        } else {
            Long fallbackTotal = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM content.article a WHERE " + predicate + typePredicate, parameters, Long.class);
            total = fallbackTotal == null ? 0L : fallbackTotal;
        }
        return PageResult.of(items, pageable, total);
    }

    @Override
    public PageResult<SearchRow> findByAuthor(
            long authorId, ArticleType type, AuthorWorkSort sort, String keyword, PageWindow pageable, ContentRating viewerRating
    ) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("authorId", authorId)
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String normalizedKeyword = keyword == null ? null : keyword.trim();
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) {
            normalizedKeyword = null;
        }
        String keywordPredicate = "";
        if (normalizedKeyword != null) {
            keywordPredicate = """
                     AND (
                        a.title ILIKE :keywordPattern ESCAPE '\\'
                        OR EXISTS (
                            SELECT 1
                            FROM content.article_tag at
                            JOIN content.tag t ON t.id = at.tag_id
                            WHERE at.article_id = a.id
                              AND t.name ILIKE :keywordPattern ESCAPE '\\'
                        )
                    )
                    """;
            parameters.addValue("keywordPattern", "%" + SqlLikePatterns.escape(normalizedKeyword) + "%");
        }
        AuthorWorkSort effectiveSort = sort == null ? AuthorWorkSort.LATEST : sort;
        String matchedOrder = switch (effectiveSort) {
            case LATEST -> " ORDER BY m.published_at DESC, m.id DESC ";
            case VIEWS -> " ORDER BY m.views DESC, m.published_at DESC, m.id DESC ";
            case LIKES -> " ORDER BY m.likes DESC, m.published_at DESC, m.id DESC ";
        };
        String selectedOrder = switch (effectiveSort) {
            case LATEST -> " ORDER BY selected.published_at DESC, selected.id DESC ";
            case VIEWS -> " ORDER BY selected.views DESC, selected.published_at DESC, selected.id DESC ";
            case LIKES -> " ORDER BY selected.likes DESC, selected.published_at DESC, selected.id DESC ";
        };
        String predicate = " a.author_id = :authorId AND " + ContentVisibilitySql.VISIBLE_TO_VIEWER
                + typePredicate + keywordPredicate
                + ContentVisibilitySql.enabledTypes(access, parameters);
        String singlePassCte = """
                WITH matched AS MATERIALIZED (
                    SELECT a.id, a.published_at,
                           COALESCE(s.view_count, 0) AS views,
                           COALESCE(s.like_count, 0) AS likes
                    FROM content.article a LEFT JOIN content.article_stat s ON s.article_id = a.id
                    WHERE %s
                ), total_count AS (
                    SELECT count(*) AS total FROM matched
                ), selected AS MATERIALIZED (
                    SELECT m.id, m.published_at, m.views, m.likes, total_count.total
                    FROM matched m CROSS JOIN total_count
                    %s
                    LIMIT :limit OFFSET :offset
                )
                """.formatted(predicate, matchedOrder);
        String cards = selectedCardSelect().replace("SELECT a.id,", "SELECT selected.total, a.id,");
        List<CountedRow> countedRows = jdbc.query(singlePassCte + cards + selectedOrder, parameters,
                (row, index) -> new CountedRow(mapRow(row, index), row.getLong("total")));
        List<SearchRow> items = enrichGames(countedRows.stream().map(CountedRow::item).toList());
        long total;
        if (!countedRows.isEmpty()) {
            total = countedRows.getFirst().total();
        } else if (pageable.offset() == 0) {
            total = 0L;
        } else {
            Long fallbackTotal = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM content.article a WHERE " + predicate, parameters, Long.class);
            total = fallbackTotal == null ? 0L : fallbackTotal;
        }
        return PageResult.of(items, pageable, total);
    }

    @Override
    public PageResult<SearchRow> findOwned(long ownerId, ArticleType type, PageWindow pageable) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String predicate = """
                a.author_id = :ownerId
                AND a.deleted_at IS NULL
                """ + typePredicate;
        List<SearchRow> items = enrichGames(jdbc.query(cardSelect() + " WHERE " + predicate
                + " ORDER BY a.updated_at DESC, a.id DESC LIMIT :limit OFFSET :offset ", parameters, this::mapRow));
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a WHERE " + predicate,
                parameters, Long.class);
        return PageResult.of(items, pageable, total == null ? 0L : total);
    }

    @Override
    public PageResult<SearchRow> findFavorites(
            long ownerId, Long viewerId, Long collectionId, ArticleType type, String keyword,
            PageWindow pageable, ContentRating viewerRating
    ) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("viewerId", viewerId == null ? -1L : viewerId)
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        String joins = """
                JOIN collection.collection_article favorite ON favorite.article_id = a.id
                JOIN collection.user_collection collection ON collection.id = favorite.collection_id
                """;
        String collectionPredicate = "";
        if (collectionId != null) {
            collectionPredicate = " AND collection.id = :collectionId ";
            parameters.addValue("collectionId", collectionId);
        }
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String normalizedKeyword = keyword == null ? null : keyword.trim();
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) {
            normalizedKeyword = null;
        }
        String keywordPredicate = "";
        if (normalizedKeyword != null) {
            keywordPredicate = """
                     AND (
                        a.title ILIKE :keywordPattern ESCAPE '\\'
                        OR EXISTS (
                            SELECT 1
                            FROM content.article_tag at
                            JOIN content.tag t ON t.id = at.tag_id
                            WHERE at.article_id = a.id
                              AND t.name ILIKE :keywordPattern ESCAPE '\\'
                        )
                    )
                    """;
            parameters.addValue("keywordPattern", "%" + SqlLikePatterns.escape(normalizedKeyword) + "%");
        }
        String predicate = """
                collection.owner_id = :ownerId
                AND (collection.visibility = 'PUBLIC' OR collection.owner_id = :viewerId)
                AND (a.visibility = 'PUBLIC' OR collection.owner_id = :viewerId)
                """ + collectionPredicate + typePredicate + keywordPredicate
                + "AND " + ContentVisibilitySql.READABLE_BY_MEMBER + " AND a.content_rating IN (:viewerRatings)"
                + ContentVisibilitySql.enabledTypes(access, parameters);
        String singlePassCte = """
                WITH matched AS MATERIALIZED (
                    SELECT a.id, MAX(favorite.created_at) AS collected_at
                    FROM content.article a
                """ + joins
                + "\nWHERE " + predicate + "\n"
                + """
                    GROUP BY a.id
                ), total_count AS (
                    SELECT count(*) AS total FROM matched
                ), selected AS MATERIALIZED (
                    SELECT m.id, m.collected_at, total_count.total
                    FROM matched m CROSS JOIN total_count
                    ORDER BY m.collected_at DESC, m.id DESC
                    LIMIT :limit OFFSET :offset
                )
                """;
        String cards = selectedCardSelect().replace("SELECT a.id,", "SELECT selected.total, a.id,");
        List<CountedRow> countedRows = jdbc.query(
                singlePassCte + cards + " ORDER BY selected.collected_at DESC, selected.id DESC ",
                parameters,
                (row, index) -> new CountedRow(mapRow(row, index), row.getLong("total")));
        List<SearchRow> items = enrichGames(countedRows.stream().map(CountedRow::item).toList());
        long total;
        if (!countedRows.isEmpty()) {
            total = countedRows.getFirst().total();
        } else if (pageable.offset() == 0) {
            total = 0L;
        } else {
            Long fallbackTotal = jdbc.queryForObject(
                    "SELECT COUNT(DISTINCT a.id) FROM content.article a " + joins + " WHERE " + predicate,
                    parameters, Long.class);
            total = fallbackTotal == null ? 0L : fallbackTotal;
        }
        return PageResult.of(items, pageable, total);
    }

    private List<SearchRow> enrichGames(List<SearchRow> items) {
        if (items.isEmpty()) return items;
        Map<Long, Long> coverByGameId = new LinkedHashMap<>();
        items.forEach(row -> {
            if (row.type() == ArticleType.GAME) coverByGameId.put(row.id(), row.coverAssetId());
        });
        if (coverByGameId.isEmpty()) return items;
        Map<Long, JdbcGamePreviewBatchLoader.GameExtras> extrasByGame = JdbcGamePreviewBatchLoader.load(jdbc, coverByGameId);
        return items.stream().map(row -> {
            if (!(row.preview() instanceof ContentFeedReader.GameData game)) return row;
            var extras = extrasByGame.getOrDefault(row.id(), JdbcGamePreviewBatchLoader.GameExtras.EMPTY);
            var enriched = new ContentFeedReader.GameData(game.engine(), extras.platforms(), extras.screenshotAssetIds());
            return new SearchRow(row.id(), row.authorId(), row.title(), row.summary(), row.coverAssetId(),
                    row.type(), row.status(), row.rating(), row.tags(), row.viewCount(), row.likeCount(),
                    row.createdAt(), row.updatedAt(), enriched, row.commentCount(), row.favoriteCount(), row.publishedAt());
        }).toList();
    }

    private static String cardSelect() {
        return SEARCH_SELECT;
    }

    private static String selectedCardSelect() {
        return SEARCH_SELECT.replace("FROM content.article a",
                "FROM selected JOIN LATERAL (SELECT * FROM content.article WHERE id=selected.id OFFSET 0) a ON TRUE");
    }

    private SearchRow mapRow(ResultSet rs, int rowNumber) throws SQLException {
        ArticleType type = ArticleType.valueOf(rs.getString("article_type"));
        ContentFeedReader.PreviewData preview = switch (type) {
            case VIDEO -> new ContentFeedReader.VideoData(nullableLong(rs, "video_duration_ms"));
            case MUSIC -> new ContentFeedReader.MusicData(rs.getString("music_artist"), rs.getString("album_title"),
                    nullableLong(rs, "music_duration_ms"));
            case LITERATURE -> new ContentFeedReader.LiteratureData(rs.getInt("word_count"), rs.getInt("reading_minutes"));
            case GALLERY -> new ContentFeedReader.GalleryData(rs.getString("layout_style"));
            case GAME -> new ContentFeedReader.GameData(rs.getString("engine"));
        };
        OffsetDateTime published = rs.getObject("published_at", OffsetDateTime.class);
        return new SearchRow(
                rs.getLong("id"), rs.getLong("author_id"), rs.getString("title"), rs.getString("summary"),
                nullableLong(rs, "effective_cover_asset_id"), type,
                ArticleStatus.valueOf(rs.getString("status")),
                ContentRating.valueOf(rs.getString("content_rating")), tags(rs.getArray("tags")),
                rs.getLong("view_count"), rs.getLong("like_count"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), preview,
                rs.getLong("comment_count"), rs.getLong("favorite_count"), published == null ? null : published.toInstant()
        );
    }

    private static List<String> tags(Array array) throws SQLException {
        if (array == null) return List.of();
        Object raw = array.getArray();
        return raw instanceof String[] values ? Arrays.stream(values).filter(Objects::nonNull).toList() : List.of();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    /** 内容分级缺失时按最严格的 GENERAL 兜底，确保默认失败方向为收紧可见范围。 */
    private static List<String> ratingNames(ContentRating viewerRating) {
        return (viewerRating == null ? ContentRating.GENERAL : viewerRating).atMostNames();
    }
}
