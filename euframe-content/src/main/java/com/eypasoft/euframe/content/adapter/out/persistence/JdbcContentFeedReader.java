package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;

import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内容信息流的 JDBC 读取适配器。
 *
 * <p>按作品类型选择预览投影和关联表，混合信息流加载全部类型所需的列。
 * {@link Projection#of} 与 {@link #mapRow} 必须同步覆盖各类型，避免结果集中缺少对应预览字段。</p>
 */
@Repository
public class JdbcContentFeedReader implements ContentFeedReader {

    private static final String SELECT_HEAD = """
            SELECT a.id, a.author_id, a.article_type, a.title, a.summary, a.editor_recommendation, a.published_at,
                   COALESCE(s.view_count, 0) AS view_count,
                   COALESCE(s.like_count, 0) AS like_count,
                   COALESCE(s.comment_count, 0) AS comment_count,
                   COALESCE(s.favorite_count, 0) AS favorite_count,
            """;

    private static final String FROM_BASE = """
            FROM content.article a
            LEFT JOIN content.article_stat s ON s.article_id = a.id
            """;

    /** 名次加权的平滑项：越大越接近均匀随机，越小越偏向榜首。 */
    static final int SHUFFLE_SMOOTHING = 10;

    /** 随机轮换每次沿热度索引读取的有界分带大小。 */
    static final int SHUFFLE_BAND_SIZE = 200;

    private static final String WHERE_PUBLIC = "WHERE " + ContentVisibilitySql.VISIBLE_TO_VIEWER + "\n";

    // ---- 各类型的 join 片段。LATERAL 取该文章排序最前的一条子项作为预览来源。 ----

    private static final String JOIN_VIDEO_EPISODE = """
            LEFT JOIN LATERAL (
                SELECT e.poster_asset_id, e.duration_ms
                FROM content.video_episode e
                WHERE e.article_id = a.id
                ORDER BY e.position, e.id
                LIMIT 1
            ) video ON TRUE
            """;

    private static final String JOIN_MUSIC = """
            LEFT JOIN content.music_article music ON music.article_id = a.id
            LEFT JOIN LATERAL (
                SELECT t.cover_asset_id, t.artist, t.duration_ms
                FROM content.music_track t
                WHERE t.article_id = a.id
                ORDER BY t.position, t.id
                LIMIT 1
            ) music_track ON TRUE
            """;

    private static final String JOIN_LITERATURE = """
            LEFT JOIN content.literature_article literature ON literature.article_id = a.id
            """;

    private static final String JOIN_GALLERY = """
            LEFT JOIN content.gallery_article gallery ON gallery.article_id = a.id
            LEFT JOIN LATERAL (
                SELECT i.thumbnail_asset_id, i.image_asset_id
                FROM content.gallery_image i
                WHERE i.article_id = a.id
                ORDER BY i.position, i.id
                LIMIT 1
            ) gallery_image ON TRUE
            """;

    private static final String JOIN_GAME = """
            LEFT JOIN content.game_article game ON game.article_id = a.id
            """;

    // ---- 各类型的预览列与封面回退表达式 ----

    private static final String PREVIEW_VIDEO = "video.duration_ms AS video_duration_ms";
    private static final String PREVIEW_MUSIC = """
            COALESCE(music_track.artist, music.album_artist) AS music_artist,
                   music.album_title,
                   music_track.duration_ms AS music_duration_ms""";
    private static final String PREVIEW_LITERATURE = "literature.word_count, literature.reading_minutes";
    private static final String PREVIEW_GALLERY = "gallery.layout_style";
    private static final String PREVIEW_GAME = "game.engine";

    private static final String COVER_VIDEO = "COALESCE(a.cover_asset_id, video.poster_asset_id)";
    private static final String COVER_MUSIC = "COALESCE(a.cover_asset_id, music_track.cover_asset_id)";
    private static final String COVER_GALLERY =
            "COALESCE(a.cover_asset_id, gallery_image.thumbnail_asset_id, gallery_image.image_asset_id)";
    private static final String COVER_PLAIN = "a.cover_asset_id";

    /** 混合 feed：无法裁剪，封面回退按行的类型分派。 */
    private static final String COVER_MIXED = """
            COALESCE(a.cover_asset_id,
                       CASE a.article_type
                           WHEN 'VIDEO' THEN video.poster_asset_id
                           WHEN 'MUSIC' THEN music_track.cover_asset_id
                           WHEN 'GALLERY' THEN COALESCE(gallery_image.thumbnail_asset_id, gallery_image.image_asset_id)
                           ELSE NULL
                       END
                   )""";

    private final NamedParameterJdbcTemplate jdbc;
    private final BusinessClock clock;
    private final ContentAccessPolicy access;

    public JdbcContentFeedReader(NamedParameterJdbcTemplate jdbc, BusinessClock clock,
                                ContentAccessPolicy access) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.access = access;
    }

    /**
     * 一种类型（或混合）所需的 SQL 投影：封面回退表达式、预览列、join 片段。
     */
    private record Projection(String cover, String previewColumns, String joins) {

        static Projection of(ArticleType type) {
            if (type == null) {
                return new Projection(
                        COVER_MIXED,
                        PREVIEW_VIDEO + ",\n       " + PREVIEW_MUSIC + ",\n       "
                                + PREVIEW_LITERATURE + ",\n       " + PREVIEW_GALLERY + ",\n       " + PREVIEW_GAME,
                        JOIN_VIDEO_EPISODE + JOIN_MUSIC + JOIN_LITERATURE + JOIN_GALLERY + JOIN_GAME
                );
            }
            return switch (type) {
                case VIDEO -> new Projection(COVER_VIDEO, PREVIEW_VIDEO, JOIN_VIDEO_EPISODE);
                case MUSIC -> new Projection(COVER_MUSIC, PREVIEW_MUSIC, JOIN_MUSIC);
                case LITERATURE -> new Projection(COVER_PLAIN, PREVIEW_LITERATURE, JOIN_LITERATURE);
                case GALLERY -> new Projection(COVER_GALLERY, PREVIEW_GALLERY, JOIN_GALLERY);
                case GAME -> new Projection(COVER_PLAIN, PREVIEW_GAME, JOIN_GAME);
            };
        }
    }

    @Override
    public List<FeedRow> read(FeedRequest request) {
        // 分级上限缺失按最严（GENERAL）处理：门禁的失败方向必须是收紧
        ContentRating viewerRating = request.viewerRating() == null
                ? ContentRating.GENERAL : request.viewerRating();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("limit", request.limit())
                .addValue("viewerRatings", viewerRating.atMostNames());
        // Select a bounded candidate page before any per-card lateral joins.
        StringBuilder filters = new StringBuilder(ContentVisibilitySql.enabledTypes(access, parameters));
        if (request.type() != null) {
            filters.append(" AND a.article_type = :articleType ");
            parameters.addValue("articleType", request.type().name());
        }
        if (!request.termIds().isEmpty()) {
            filters.append(" AND EXISTS (SELECT 1 FROM content.article_taxonomy atx"
                    + " WHERE atx.article_id = a.id AND atx.term_id IN (:termIds)) ");
            parameters.addValue("termIds", request.termIds());
        }
        // TRENDING 的排序键是算出来的列，keyset 条件只能加在外层（见 trendingCandidates）
        if (request.cursor() != null && request.sort() == FeedSort.LATEST) {
            filters.append("""
                     AND (
                         a.published_at < :cursorPublishedAt
                         OR (a.published_at = :cursorPublishedAt AND a.id < :cursorId)
                     )
                    """);
            parameters.addValue("cursorPublishedAt", OffsetDateTime.ofInstant(
                    request.cursor().publishedAt(), java.time.ZoneOffset.UTC
            ));
            parameters.addValue("cursorId", request.cursor().id());
        }
        String candidateSql;
        if (!request.authorIds().isEmpty()) {
            parameters.addValue("authorIds", request.authorIds());
            candidateSql = authorTimelineCandidates(filters);
        } else if (request.sort() == FeedSort.CURATED) {
            candidateSql = curatedCandidates(filters, request, parameters);
        } else if (request.sort() == FeedSort.TRENDING) {
            if (request.seed() != null) {
                return readSeededTrending(filters, request, parameters, viewerRating);
            }
            candidateSql = trendingCandidates(filters, request, parameters);
        } else {
            // 按发布时间倒序检索候选集无需关联统计表，仅扫描文章主表索引。
            candidateSql = "SELECT a.id, a.published_at FROM content.article a " + WHERE_PUBLIC + filters
                    + " ORDER BY a.published_at DESC,a.id DESC LIMIT :limit";
        }
        boolean trending = request.sort() == FeedSort.TRENDING && request.authorIds().isEmpty();
        String orderBy;
        if (request.sort() == FeedSort.CURATED && request.authorIds().isEmpty()) {
            orderBy = "candidates.curated_tier ASC, candidates.curated_ord ASC, a.id DESC";
        } else if (trending) {
            orderBy = "candidates.rank_key DESC, a.id DESC";
        } else {
            orderBy = "candidates.published_at DESC, a.id DESC";
        }
        return fetchCards(candidateSql, parameters, request.type(), trending, orderBy);
    }

    /** 顺序由调用方决定（推荐、浏览历史），这里只负责可见性过滤与装配。 */
    @Override
    public List<FeedRow> readByIds(Collection<Long> articleIds, ContentRating viewerRating) {
        if (articleIds.isEmpty()) return List.of();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("viewerRatings", (viewerRating == null ? ContentRating.GENERAL : viewerRating).atMostNames())
                .addValue("articleIds", articleIds);
        String candidateSql = "SELECT a.id, a.published_at FROM content.article a " + WHERE_PUBLIC
                + " AND a.id IN (:articleIds)" + ContentVisibilitySql.enabledTypes(access, parameters);
        return fetchCards(candidateSql, parameters, null, false, "a.id DESC");
    }

    /**
     * 把一组候选（{@code candidates} 至少有 id、published_at 两列，热度排序另有 rank_key）装配成完整卡片：
     * 先物化候选，再只对这些行做按类型的预览 join，最后批量补标签。
     */
    private List<FeedRow> fetchCards(String candidateSql, MapSqlParameterSource parameters, ArticleType type,
                                     boolean trending, String orderBy) {
        var projection = Projection.of(type);
        String sql = "WITH candidates AS MATERIALIZED (" + candidateSql + ") "
                + SELECT_HEAD + projection.cover() + " AS effective_cover_asset_id, " + projection.previewColumns() + ", "
                + (trending ? "candidates.rank_key" : "CAST(0 AS double precision)") + " AS rank_key "
                + FROM_BASE + " JOIN candidates ON candidates.id=a.id " + projection.joins()
                + " ORDER BY " + orderBy;

        List<MutableFeedRow> rows = jdbc.query(sql, parameters, this::mapRow);
        if (rows.isEmpty()) return List.of();
        List<Long> articleIds = rows.stream().map(MutableFeedRow::id).toList();
        Map<Long, List<String>> tags = new LinkedHashMap<>();
        jdbc.query("""
                SELECT at.article_id, t.name
                FROM content.article_tag at
                JOIN content.tag t ON t.id = at.tag_id
                WHERE at.article_id IN (:articleIds)
                ORDER BY at.article_id, at.position, t.id
                """, Map.of("articleIds", articleIds), rs -> {
            while (rs.next()) {
                tags.computeIfAbsent(rs.getLong("article_id"), ignored -> new ArrayList<>())
                        .add(rs.getString("name"));
            }
            return null;
        });
        Map<Long, Long> coverByGameId = new LinkedHashMap<>();
        rows.forEach(row -> {
            if (row.type() == ArticleType.GAME) coverByGameId.put(row.id(), row.coverAssetId());
        });
        Map<Long, JdbcGamePreviewBatchLoader.GameExtras> gameExtras = JdbcGamePreviewBatchLoader.load(jdbc, coverByGameId);
        return rows.stream().map(row -> {
            PreviewData preview = row.preview();
            if (preview instanceof GameData game) {
                var extras = gameExtras.getOrDefault(row.id(), JdbcGamePreviewBatchLoader.GameExtras.EMPTY);
                preview = new GameData(game.engine(), extras.platforms(), extras.screenshotAssetIds());
            }
            return row.toFeedRow(tags.getOrDefault(row.id(), List.of()), preview);
        }).toList();
    }

    /**
     * 热度候选页优先沿 {@code content.article_trending_score} 索引按 top-N 扫描，避免运行时聚合 30 天浏览明细与全表窗口排序。
     * 先按当前可见范围与筛选条件执行一次轻量的 {@code EXISTS} 检查（命中部分索引），
     * 有近期浏览时按 {@code recent_trending_score} 排序，否则回退到 {@code historical_trending_score}。
     */
    private String trendingCandidates(CharSequence filters, FeedRequest request, MapSqlParameterSource parameters) {
        String scoreColumn = hasRecentViews(filters, parameters)
                ? ContentEngagementSql.RECENT_SCORE_COLUMN
                : ContentEngagementSql.HISTORICAL_SCORE_COLUMN;
        String keyset = "";
        if (request.cursor() != null) {
            parameters.addValue("cursorRankKey", request.cursor().rankKey());
            parameters.addValue("cursorId", request.cursor().id());
            keyset = " AND (" + scoreColumn + ", ts.article_id) < (:cursorRankKey, :cursorId)";
        }
        return "SELECT a.id, a.published_at, " + scoreColumn + " AS rank_key "
                + "FROM content.article_trending_score ts "
                + "JOIN content.article a ON a.id = ts.article_id "
                + WHERE_PUBLIC + filters + keyset
                + " ORDER BY " + scoreColumn + " DESC, ts.article_id DESC LIMIT :limit";
    }

    /**
     * 携带随机种子时采用有界分带轮换：每步沿物化热度索引读取至多 {@link #SHUFFLE_BAND_SIZE} 条可见作品，
     * 在内存中按 {@code ln(max(u(id, seed), 1e-12)) * (sqrt(localRank) + SHUFFLE_SMOOTHING)} 确定性打乱，
     * 仅在当前分带剩余条目不足 {@code limit} 时才用上一分带尾部的 {@code (baseScore, id)} 推进下一分带，
     * 最后仅对选中的 {@code limit} 篇作品执行 {@link #fetchCards} 卡片水合。
     */
    private List<FeedRow> readSeededTrending(CharSequence filters, FeedRequest request,
                                             MapSqlParameterSource baseParameters, ContentRating viewerRating) {
        if (request.limit() <= 0) return List.of();
        String scoreColumn = hasRecentViews(filters, baseParameters)
                ? ContentEngagementSql.RECENT_SCORE_COLUMN
                : ContentEngagementSql.HISTORICAL_SCORE_COLUMN;
        long seed = request.seed();
        FeedCursor cursor = request.cursor();
        Double bandStartScore = cursor == null ? null : cursor.bandStartScore();
        Long bandStartId = cursor == null ? null : cursor.bandStartId();
        boolean resumingBand = cursor != null;

        List<SelectedCandidate> selected = new ArrayList<>(request.limit());
        while (selected.size() < request.limit()) {
            List<BandRow> rawBand = fetchTrendingBand(scoreColumn, filters, baseParameters, bandStartScore, bandStartId);
            if (rawBand.isEmpty()) break;

            List<ShuffledCandidate> shuffled = shuffleBand(rawBand, seed);
            for (ShuffledCandidate candidate : shuffled) {
                if (resumingBand && !isAfterCursor(candidate, cursor)) continue;
                selected.add(new SelectedCandidate(candidate.id(), candidate.rankKey(), bandStartScore, bandStartId));
                if (selected.size() >= request.limit()) break;
            }
            resumingBand = false;

            if (selected.size() >= request.limit() || rawBand.size() < SHUFFLE_BAND_SIZE) break;
            BandRow tail = rawBand.getLast();
            bandStartScore = tail.baseScore();
            bandStartId = tail.id();
        }
        if (selected.isEmpty()) return List.of();

        List<Long> selectedIds = selected.stream().map(SelectedCandidate::id).toList();
        MapSqlParameterSource cardParams = new MapSqlParameterSource()
                .addValue("viewerRatings", viewerRating.atMostNames())
                .addValue("articleIds", selectedIds);
        String candidateSql = "SELECT a.id, a.published_at, CAST(0 AS double precision) AS rank_key "
                + "FROM content.article a " + WHERE_PUBLIC
                + " AND a.id IN (:articleIds)" + ContentVisibilitySql.enabledTypes(access, cardParams);
        List<FeedRow> hydrated = fetchCards(candidateSql, cardParams, request.type(), true, "a.id DESC");
        Map<Long, FeedRow> byId = new LinkedHashMap<>(hydrated.size());
        for (FeedRow row : hydrated) {
            byId.put(row.id(), row);
        }
        List<FeedRow> ordered = new ArrayList<>(selected.size());
        for (SelectedCandidate candidate : selected) {
            FeedRow row = byId.get(candidate.id());
            if (row != null) {
                ordered.add(new FeedRow(
                        row.id(), row.authorId(), row.type(), row.title(), row.summary(),
                        row.coverAssetId(), row.publishedAt(), row.viewCount(), row.likeCount(),
                        row.commentCount(), row.favoriteCount(), row.tags(), row.preview(),
                        candidate.rankKey(), row.editorRecommendation(),
                        candidate.bandStartScore(), candidate.bandStartId()
                ));
            }
        }
        return ordered;
    }

    private List<BandRow> fetchTrendingBand(String scoreColumn, CharSequence filters,
                                            MapSqlParameterSource baseParameters,
                                            Double bandStartScore, Long bandStartId) {
        MapSqlParameterSource bandParams = new MapSqlParameterSource(baseParameters.getValues())
                .addValue("bandSize", SHUFFLE_BAND_SIZE);
        String bandBoundary = "";
        if (bandStartScore != null && bandStartId != null) {
            bandParams.addValue("bandStartScore", bandStartScore);
            bandParams.addValue("bandStartId", bandStartId);
            bandBoundary = " AND (" + scoreColumn + ", ts.article_id) < (:bandStartScore, :bandStartId)";
        }
        String sql = "SELECT a.id, " + scoreColumn + " AS base_score "
                + "FROM content.article_trending_score ts "
                + "JOIN content.article a ON a.id = ts.article_id "
                + WHERE_PUBLIC + filters + bandBoundary
                + " ORDER BY " + scoreColumn + " DESC, ts.article_id DESC LIMIT :bandSize";
        return jdbc.query(sql, bandParams, (rs, rowNum) -> new BandRow(rs.getLong("id"), rs.getDouble("base_score")));
    }

    private static List<ShuffledCandidate> shuffleBand(List<BandRow> rawBand, long seed) {
        List<ShuffledCandidate> shuffled = new ArrayList<>(rawBand.size());
        for (int i = 0; i < rawBand.size(); i++) {
            BandRow row = rawBand.get(i);
            int localRank = i + 1;
            double u = uniformHash(row.id(), seed);
            double rankKey = Math.log(Math.max(u, 1e-12)) * (Math.sqrt(localRank) + SHUFFLE_SMOOTHING);
            shuffled.add(new ShuffledCandidate(row.id(), rankKey));
        }
        shuffled.sort(Comparator.comparingDouble(ShuffledCandidate::rankKey).reversed()
                .thenComparing(Comparator.comparingLong(ShuffledCandidate::id).reversed()));
        return shuffled;
    }

    private static boolean isAfterCursor(ShuffledCandidate candidate, FeedCursor cursor) {
        return candidate.rankKey() < cursor.rankKey()
                || (candidate.rankKey() == cursor.rankKey() && candidate.id() < cursor.id());
    }

    /** 确定性 64 位哈希映射到 {@code (0, 1]} 区间。 */
    private static double uniformHash(long articleId, long seed) {
        long z = mix64(articleId) ^ mix64(seed + 0x9E3779B97F4A7C15L);
        z = mix64(z);
        return ((z >>> 11) + 1L) * 0x1.0p-53;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private record BandRow(long id, double baseScore) { }

    private record ShuffledCandidate(long id, double rankKey) { }

    private record SelectedCandidate(long id, double rankKey, Double bandStartScore, Long bandStartId) { }

    /**
     * 分区 Hero 候选：优先按编辑配置的精选顺位（tier = 0）返回对当前查看者可见的作品；
     * 当可见精选数不足 {@code :limit} 时，自动排除已入选 ID 并沿物化热度索引（tier = 1）补齐剩余席位。
     * 若编辑已配置满额可见精选，补齐分支的 {@code LIMIT 0} 直接短路，不扫描热度池。
     */
    private String curatedCandidates(CharSequence filters, FeedRequest request, MapSqlParameterSource parameters) {
        String scoreColumn = hasRecentViews(filters, parameters)
                ? ContentEngagementSql.RECENT_SCORE_COLUMN
                : ContentEngagementSql.HISTORICAL_SCORE_COLUMN;
        String pickTypeFilter = request.type() != null ? " AND hp.article_type = :articleType " : "";
        String pickedCte = "SELECT a.id, a.published_at, 0 AS curated_tier, "
                + "row_number() OVER (ORDER BY hp.article_type ASC, hp.position ASC)::double precision AS curated_ord "
                + "FROM content.hero_pick hp "
                + "JOIN content.article a ON a.id = hp.article_id AND a.article_type = hp.article_type "
                + WHERE_PUBLIC + pickTypeFilter + filters
                + " ORDER BY hp.article_type ASC, hp.position ASC LIMIT :limit";
        String backfillQuery = "SELECT a.id, a.published_at, 1 AS curated_tier, "
                + "(-(" + scoreColumn + "))::double precision AS curated_ord "
                + "FROM content.article_trending_score ts "
                + "JOIN content.article a ON a.id = ts.article_id "
                + WHERE_PUBLIC + filters
                + " AND NOT EXISTS (SELECT 1 FROM picked p WHERE p.id = a.id) "
                + "ORDER BY " + scoreColumn + " DESC, ts.article_id DESC "
                + "LIMIT GREATEST(:limit - (SELECT COUNT(*) FROM picked), 0)";
        return "WITH picked AS MATERIALIZED (" + pickedCte + ") "
                + "SELECT picked.id, picked.published_at, picked.curated_tier, picked.curated_ord FROM picked "
                + "UNION ALL (" + backfillQuery + ")";
    }

    private boolean hasRecentViews(CharSequence filters, MapSqlParameterSource parameters) {
        Boolean exists = jdbc.queryForObject(
                ContentEngagementSql.hasRecentViewsSql(ContentVisibilitySql.VISIBLE_TO_VIEWER + filters),
                parameters, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    /**
     * 关注动态候选查询：对每位被关注作者沿 {@code idx_article_author_public_published} 索引各取最新 {@code :limit} 篇，
     * 再执行外层有序归并截取前 {@code :limit} 篇。
     *
     * <p>通过 {@code unnest + CROSS JOIN LATERAL} 将中间归并规模上界约束为「关注作者数 × 页大小」，
     * 避免 {@code author_id IN (...) ORDER BY published_at LIMIT n} 在低频发文场景下退化为全站时间线索引扫描
     * 或全量拉取作者历史作品后排序。</p>
     */
    private static String authorTimelineCandidates(CharSequence filters) {
        return "SELECT picked.id, picked.published_at"
                + " FROM unnest(CAST(ARRAY[:authorIds] AS bigint[])) AS followed(author_id)"
                + " CROSS JOIN LATERAL (SELECT a.id, a.published_at FROM content.article a "
                + WHERE_PUBLIC + " AND a.author_id = followed.author_id " + filters
                + " ORDER BY a.published_at DESC, a.id DESC LIMIT :limit) picked"
                + " ORDER BY picked.published_at DESC, picked.id DESC LIMIT :limit";
    }

    private MutableFeedRow mapRow(ResultSet rs, int rowNumber) throws SQLException {
        ArticleType type = ArticleType.valueOf(rs.getString("article_type"));
        PreviewData preview = switch (type) {
            case VIDEO -> new VideoData(nullableLong(rs, "video_duration_ms"));
            case MUSIC -> new MusicData(
                    rs.getString("music_artist"), rs.getString("album_title"), nullableLong(rs, "music_duration_ms")
            );
            case LITERATURE -> new LiteratureData(rs.getInt("word_count"), rs.getInt("reading_minutes"));
            case GALLERY -> new GalleryData(rs.getString("layout_style"));
            case GAME -> new GameData(rs.getString("engine"));
        };
        return new MutableFeedRow(
                rs.getLong("id"), rs.getLong("author_id"), type, rs.getString("title"), rs.getString("summary"),
                nullableLong(rs, "effective_cover_asset_id"),
                rs.getObject("published_at", OffsetDateTime.class).toInstant(),
                rs.getLong("view_count"), rs.getLong("like_count"), rs.getLong("comment_count"),
                rs.getLong("favorite_count"), preview, rs.getDouble("rank_key"), rs.getString("editor_recommendation")
        );
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private record MutableFeedRow(
            long id, long authorId, ArticleType type, String title, String summary, Long coverAssetId,
            java.time.Instant publishedAt, long viewCount, long likeCount, long commentCount,
            long favoriteCount, PreviewData preview, double rankKey, String editorRecommendation
    ) {
        FeedRow toFeedRow(List<String> tags, PreviewData resolvedPreview) {
            return new FeedRow(id, authorId, type, title, summary, coverAssetId, publishedAt,
                    viewCount, likeCount, commentCount, favoriteCount, tags, resolvedPreview, rankKey, editorRecommendation);
        }
    }
}
