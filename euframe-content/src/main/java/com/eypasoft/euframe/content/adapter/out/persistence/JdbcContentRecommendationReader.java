package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;

import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.out.ContentRecommendationReader;
import com.eypasoft.euframe.content.api.query.ContentFeatures;
import com.eypasoft.euframe.content.api.query.ScoredContent;
import com.eypasoft.euframe.content.api.query.TagStatistics;
import com.eypasoft.euframe.content.api.query.TitleMatch;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 推荐的只读查询。可见性一律走 {@link ContentVisibilitySql}：召回的每一路、补特征，都只碰查看者看得到的作品。
 *
 * <p>开发库（千部作品、1.9 万条作品标签）上每条都在毫秒级：标签召回沿 idx_article_tag_tag_article 按标签取，
 * 新作与关注作者分别走 idx_article_public_latest、idx_article_author_public_published；
 * 热度键是算出来的列，要给全部可见作品算一遍（同首页热度排序，作品量到十万级时改为落库的热度列）。</p>
 */
@Repository
public class JdbcContentRecommendationReader implements ContentRecommendationReader {

    private static final String FEATURES = """
            SELECT a.id, a.author_id, a.article_type, a.published_at,
                   COALESCE(array_agg(at.tag_id ORDER BY at.position, at.tag_id)
                            FILTER (WHERE at.tag_id IS NOT NULL), '{}') AS tag_ids
            FROM content.article a
            LEFT JOIN content.article_tag at ON at.article_id = a.id
            WHERE a.id IN (:articleIds) AND %s
            GROUP BY a.id
            """;

    private static final String CORPUS_SIZE =
            "SELECT count(*) FROM content.article a WHERE " + ContentVisibilitySql.PUBLIC;

    private static final String DOCUMENT_FREQUENCY = """
            SELECT at.tag_id, count(*) AS df
            FROM content.article_tag at
            JOIN content.article a ON a.id = at.article_id
            WHERE %s
            GROUP BY at.tag_id
            """.formatted(ContentVisibilitySql.PUBLIC);

    /** 第二个占位符是可选的排除条件（没有要排除的作品时为空，免得绑定一个空的 IN 列表）。 */
    private static final String MATCHING_TAGS = """
            WITH profile AS (
                SELECT * FROM unnest(CAST(ARRAY[:tagIds] AS bigint[]), CAST(ARRAY[:weights] AS float8[]))
                    AS p(tag_id, weight)
            ),
            matched AS (
                SELECT at.article_id, sum(p.weight) AS affinity
                FROM profile p
                JOIN content.article_tag at ON at.tag_id = p.tag_id
                GROUP BY at.article_id
            )
            SELECT m.article_id AS id, m.affinity / sqrt(tag_count.tags) AS score
            FROM matched m
            JOIN content.article a ON a.id = m.article_id
            CROSS JOIN LATERAL (
                SELECT count(*) AS tags FROM content.article_tag x WHERE x.article_id = m.article_id
            ) tag_count
            WHERE %s%s
            ORDER BY score DESC, m.article_id DESC
            LIMIT :limit
            """;

    private static final String TRENDING = """
            SELECT a.id, %s AS score
            FROM content.article_trending_score ts
            JOIN content.article a ON a.id = ts.article_id
            WHERE %s
            ORDER BY %s DESC, ts.article_id DESC
            LIMIT :limit
            """;

    private static final String PUBLISHED_SINCE = """
            SELECT a.id, extract(epoch FROM a.published_at)::float8 AS score
            FROM content.article a
            WHERE %s AND a.published_at >= :since
            ORDER BY a.published_at DESC, a.id DESC
            LIMIT :limit
            """;

    /** 逐作者沿 idx_article_author_public_published 取最新的 limit 篇再归并（理由同关注动态，见 JdbcContentFeedReader）。 */
    private static final String PUBLISHED_BY_AUTHORS_SINCE = """
            SELECT picked.id, extract(epoch FROM picked.published_at)::float8 AS score
            FROM unnest(CAST(ARRAY[:authorIds] AS bigint[])) AS followed(author_id)
            CROSS JOIN LATERAL (
                SELECT a.id, a.published_at
                FROM content.article a
                WHERE %s AND a.author_id = followed.author_id AND a.published_at >= :since
                ORDER BY a.published_at DESC, a.id DESC
                LIMIT :limit
            ) picked
            ORDER BY picked.published_at DESC, picked.id DESC
            LIMIT :limit
            """;

    /**
     * 每部种子各做一次近邻查询：沿 idx_article_title_similarity（标题键上的 GiST 三元组索引）按距离取前几部，
     * 相似度不够的在外层滤掉。比的是去掉方括号标注的标题（V74 的 content.bare_title）。第二个占位符同 MATCHING_TAGS。
     */
    private static final String SIMILAR_TITLES = """
            SELECT seed.id AS seed_id, match.id AS article_id, match.similarity
            FROM content.article seed
            CROSS JOIN LATERAL (
                SELECT a.id,
                       similarity(content.bare_title(a.title), content.bare_title(seed.title)) AS similarity
                FROM content.article a
                WHERE %s AND a.id <> seed.id%s
                ORDER BY content.bare_title(a.title) <-> content.bare_title(seed.title)
                LIMIT :perSeedLimit
            ) match
            WHERE seed.id IN (:seedIds) AND match.similarity >= :minSimilarity
            ORDER BY seed.id, match.similarity DESC, match.id DESC
            """;

    private static final String BARE_TITLES = """
            SELECT a.id, coalesce(nullif(content.bare_title(a.title), ''), a.title) AS title
            FROM content.article a WHERE a.id IN (:articleIds) AND %s
            """.formatted(ContentVisibilitySql.READABLE_TO_VIEWER);

    private static final RowMapper<ScoredContent> SCORED =
            (rs, rowNumber) -> new ScoredContent(rs.getLong("id"), rs.getDouble("score"));

    private final NamedParameterJdbcTemplate jdbc;
    private final BusinessClock clock;
    private final ContentAccessPolicy access;

    public JdbcContentRecommendationReader(NamedParameterJdbcTemplate jdbc, BusinessClock clock,
                                          ContentAccessPolicy access) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.access = access;
    }

    @Override
    public Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating, ContentScope scope) {
        Map<Long, ContentFeatures> features = new HashMap<>();
        MapSqlParameterSource parameters = viewer(viewerRating).addValue("articleIds", articleIds);
        jdbc.query(FEATURES.formatted(visibility(scope, parameters)), parameters, rs -> {
            long id = rs.getLong("id");
            features.put(id, new ContentFeatures(
                    id, rs.getLong("author_id"), ArticleType.valueOf(rs.getString("article_type")),
                    rs.getObject("published_at", OffsetDateTime.class).toInstant(),
                    longs(rs.getArray("tag_ids"))));
        });
        return features;
    }

    @Override
    public TagStatistics tagStatistics() {
        Integer corpusSize = jdbc.getJdbcTemplate().queryForObject(CORPUS_SIZE, Integer.class);
        Map<Long, Integer> frequency = new HashMap<>();
        jdbc.getJdbcTemplate().query(DOCUMENT_FREQUENCY,
                rs -> { frequency.put(rs.getLong("tag_id"), rs.getInt("df")); });
        return new TagStatistics(corpusSize == null ? 0 : corpusSize, frequency);
    }

    @Override
    public List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                            Collection<Long> excludedIds, int limit, ContentScope scope) {
        List<Long> tagIds = new ArrayList<>(tagWeights.keySet());
        MapSqlParameterSource parameters = viewer(viewerRating)
                .addValue("tagIds", tagIds)
                .addValue("weights", tagIds.stream().map(tagWeights::get).toList())
                .addValue("limit", limit);
        String exclusion = "";
        if (!excludedIds.isEmpty()) {
            exclusion = " AND a.id NOT IN (:excludedIds)";
            parameters.addValue("excludedIds", excludedIds);
        }
        return jdbc.query(MATCHING_TAGS.formatted(visibility(scope, parameters), exclusion), parameters, SCORED);
    }

    @Override
    public List<ScoredContent> trending(ContentRating viewerRating, int limit, ContentScope scope) {
        MapSqlParameterSource parameters = viewer(viewerRating)
                .addValue("limit", limit);
        String visibility = visibility(scope, parameters);
        Boolean hasRecent = jdbc.queryForObject(
                ContentEngagementSql.hasRecentViewsSql(visibility), parameters, Boolean.class);
        String scoreColumn = Boolean.TRUE.equals(hasRecent)
                ? ContentEngagementSql.RECENT_SCORE_COLUMN
                : ContentEngagementSql.HISTORICAL_SCORE_COLUMN;
        return jdbc.query(TRENDING.formatted(scoreColumn, visibility, scoreColumn), parameters, SCORED);
    }

    @Override
    public List<ScoredContent> discover(ContentRating viewerRating, Collection<Long> excludedIds,
                                        long seed, int limit, ContentScope scope) {
        MapSqlParameterSource parameters = viewer(viewerRating).addValue("seed", seed).addValue("limit", limit);
        String filter = visibility(scope, parameters);
        if (!excludedIds.isEmpty()) {
            filter += " AND a.id NOT IN (:excludedIds)";
            parameters.addValue("excludedIds", excludedIds);
        }
        return jdbc.query("SELECT a.id, (hashtextextended(a.id::text, :seed) & 9223372036854775807)::float8 AS score"
                + " FROM content.article a WHERE " + filter + " ORDER BY score DESC, a.id DESC LIMIT :limit",
                parameters, SCORED);
    }

    @Override
    public List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit, ContentScope scope) {
        MapSqlParameterSource parameters = viewer(viewerRating)
                .addValue("since", utc(since))
                .addValue("limit", limit);
        return jdbc.query(PUBLISHED_SINCE.formatted(visibility(scope, parameters)), parameters, SCORED);
    }

    @Override
    public List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                       ContentRating viewerRating, int limit, ContentScope scope) {
        MapSqlParameterSource parameters = viewer(viewerRating)
                .addValue("authorIds", authorIds)
                .addValue("since", utc(since))
                .addValue("limit", limit);
        return jdbc.query(PUBLISHED_BY_AUTHORS_SINCE.formatted(visibility(scope, parameters)), parameters, SCORED);
    }

    @Override
    public List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                          Collection<Long> excludedIds, int perSeedLimit, double minSimilarity, ContentScope scope) {
        MapSqlParameterSource parameters = viewer(viewerRating)
                .addValue("seedIds", seedArticleIds)
                .addValue("perSeedLimit", perSeedLimit)
                .addValue("minSimilarity", minSimilarity);
        String exclusion = "";
        if (!excludedIds.isEmpty()) {
            exclusion = " AND a.id NOT IN (:excludedIds)";
            parameters.addValue("excludedIds", excludedIds);
        }
        return jdbc.query(SIMILAR_TITLES.formatted(visibility(scope, parameters), exclusion), parameters,
                (rs, rowNumber) -> new TitleMatch(rs.getLong("seed_id"), rs.getLong("article_id"), rs.getDouble("similarity")));
    }

    @Override
    public Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating) {
        Map<Long, String> titles = new HashMap<>();
        jdbc.query(BARE_TITLES, viewer(viewerRating).addValue("articleIds", articleIds),
                rs -> { titles.put(rs.getLong("id"), rs.getString("title")); });
        return titles;
    }

    /** 范围条件在排序和 LIMIT 之前执行，避免小分区被全站候选截断。 */
    private String visibility(ContentScope scope, MapSqlParameterSource parameters) {
        String visible = ContentVisibilitySql.VISIBLE_TO_VIEWER + ContentVisibilitySql.enabledTypes(access, parameters);
        if (scope.type() == null) return visible;
        parameters.addValue("scopeType", scope.type().name());
        String filter = " AND a.article_type = :scopeType";
        if (scope.category() != null) {
            parameters.addValue("scopeCategory", scope.category());
            filter += " AND EXISTS (SELECT 1 FROM content.article_taxonomy tx"
                    + " JOIN content.taxonomy_term tt ON tt.id = tx.term_id"
                    + " LEFT JOIN content.taxonomy_term pt ON pt.id = tt.parent_id"
                    + " WHERE tx.article_id = a.id AND tt.article_type = :scopeType AND tt.active"
                    + " AND ((tt.term_key = :scopeCategory AND (pt.id IS NULL OR pt.active))"
                    + "   OR (pt.term_key = :scopeCategory AND pt.active)))";
        }
        return visible + filter;
    }

    /** 分级上限缺失按最严（GENERAL）处理：门禁的失败方向必须是收紧。 */
    private static MapSqlParameterSource viewer(ContentRating viewerRating) {
        ContentRating effective = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        return new MapSqlParameterSource("viewerRatings", effective.atMostNames());
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static List<Long> longs(Array array) throws SQLException {
        if (array == null) return List.of();
        Object raw = array.getArray();
        return raw instanceof Long[] values ? Arrays.stream(values).filter(Objects::nonNull).toList() : List.of();
    }
}
