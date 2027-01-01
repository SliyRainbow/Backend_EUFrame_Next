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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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

    /** 每个标签最多沿 idx_article_tag_tag_article 倒序扫前 perTagLimit 篇，汇总后预截断到 candidateCap 再查可见性与总标签数。 */
    private static final int MIN_MATCHING_TAG_PER_TAG_LIMIT = 500;
    private static final int MIN_MATCHING_TAG_CANDIDATE_CAP = 1_000;
    private static final int DISCOVERY_PIVOTS = 12;

    /** 第二个占位符是可选的排除条件（没有要排除的作品时为空，免得绑定一个空的 IN 列表）。 */
    private static final String MATCHING_TAGS = """
            WITH profile AS (
                SELECT * FROM unnest(CAST(ARRAY[:tagIds] AS bigint[]), CAST(ARRAY[:weights] AS float8[]))
                    AS p(tag_id, weight)
            ),
            tag_postings AS (
                SELECT at.article_id, p.weight
                FROM profile p
                CROSS JOIN LATERAL (
                    SELECT at.article_id
                    FROM content.article_tag at
                    WHERE at.tag_id = p.tag_id
                    ORDER BY at.article_id DESC
                    LIMIT :perTagLimit
                ) at
            ),
            matched AS (
                SELECT tp.article_id, sum(tp.weight) AS affinity
                FROM tag_postings tp
                GROUP BY tp.article_id
                ORDER BY affinity DESC, tp.article_id DESC
                LIMIT :candidateCap
            ),
            visible AS (
                SELECT m.article_id, m.affinity
                FROM matched m
                JOIN content.article a ON a.id = m.article_id
                WHERE %s%s
            )
            SELECT v.article_id AS id, v.affinity / sqrt(tag_count.tags) AS score
            FROM visible v
            CROSS JOIN LATERAL (
                SELECT count(*) AS tags FROM content.article_tag x WHERE x.article_id = v.article_id
            ) tag_count
            ORDER BY score DESC, v.article_id DESC
            LIMIT :limit
            """;

    private static final String DISCOVER_BOUNDS = """
            SELECT
                (SELECT a.id FROM content.article a WHERE %s ORDER BY a.id ASC LIMIT 1) AS min_id,
                (SELECT a.id FROM content.article a WHERE %s ORDER BY a.id DESC LIMIT 1) AS max_id
            """;

    /**
     * 按种子确定性生成的多个 id 枢轴，沿 idx_article_public_id / idx_article_type_public_id 各取前 perPivotLimit 篇，
     * 小库或稀疏区间不足 limit 篇时从 minId 回绕补齐，仅对有界样本算 hashtextextended 排序。
     */
    private static final String DISCOVER_SAMPLED = """
            WITH pivot_sample AS (
                SELECT picked.id
                FROM unnest(CAST(ARRAY[:pivots] AS bigint[])) AS p(pivot_id)
                CROSS JOIN LATERAL (
                    SELECT a.id
                    FROM content.article a
                    WHERE %s AND a.id >= p.pivot_id
                    ORDER BY a.id ASC
                    LIMIT :perPivotLimit
                ) picked
            ),
            dedup_pivots AS MATERIALIZED (
                SELECT DISTINCT id FROM pivot_sample
            ),
            candidates AS (
                SELECT id FROM dedup_pivots
                UNION
                SELECT wrap.id
                FROM (
                    SELECT a.id
                    FROM content.article a
                    WHERE %s AND a.id >= :minId
                      AND (SELECT count(*) FROM dedup_pivots) < :limit
                    ORDER BY a.id ASC
                    LIMIT :limit
                ) wrap
            )
            SELECT c.id, (hashtextextended(c.id::text, :seed) & 9223372036854775807)::float8 AS score
            FROM candidates c
            ORDER BY score DESC, c.id DESC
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
        if (tagWeights.isEmpty() || limit <= 0) return List.of();
        List<Long> tagIds = new ArrayList<>(tagWeights.keySet());
        int perTagLimit = Math.max(limit * 4, MIN_MATCHING_TAG_PER_TAG_LIMIT);
        int candidateCap = Math.max(limit * 10, MIN_MATCHING_TAG_CANDIDATE_CAP);
        MapSqlParameterSource parameters = viewer(viewerRating)
                .addValue("tagIds", tagIds)
                .addValue("weights", tagIds.stream().map(tagWeights::get).toList())
                .addValue("perTagLimit", perTagLimit)
                .addValue("candidateCap", candidateCap)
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
        if (limit <= 0) return List.of();
        MapSqlParameterSource parameters = viewer(viewerRating).addValue("seed", seed).addValue("limit", limit);
        String filter = visibility(scope, parameters);
        if (!excludedIds.isEmpty()) {
            filter += " AND a.id NOT IN (:excludedIds)";
            parameters.addValue("excludedIds", excludedIds);
        }
        long[] bounds = jdbc.queryForObject(DISCOVER_BOUNDS.formatted(filter, filter), parameters, (rs, rowNum) -> {
            Long minId = rs.getObject("min_id", Long.class);
            Long maxId = rs.getObject("max_id", Long.class);
            return minId == null || maxId == null ? null : new long[]{minId, maxId};
        });
        if (bounds == null) return List.of();

        long minId = bounds[0];
        long maxId = bounds[1];
        List<Long> pivots = discoveryPivots(minId, maxId, seed);
        int perPivotLimit = Math.max(2, (limit * 2 + DISCOVERY_PIVOTS - 1) / DISCOVERY_PIVOTS);
        parameters.addValue("pivots", pivots)
                .addValue("perPivotLimit", perPivotLimit)
                .addValue("minId", minId);
        return jdbc.query(DISCOVER_SAMPLED.formatted(filter, filter), parameters, SCORED);
    }

    private static List<Long> discoveryPivots(long minId, long maxId, long seed) {
        if (minId >= maxId) return List.of(minId);
        long span = maxId - minId;
        long range = span + 1L;
        Set<Long> pivots = new LinkedHashSet<>(DISCOVERY_PIVOTS);
        for (int i = 0; i < DISCOVERY_PIVOTS; i++) {
            long mixed = splitMix64(seed + i * 0x9E3779B97F4A7C15L);
            long offset = range == 0L ? mixed : Long.remainderUnsigned(mixed, range);
            pivots.add(minId + offset);
        }
        return new ArrayList<>(pivots);
    }

    private static long splitMix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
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
