package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内容 feed 的读取适配器。
 *
 * <p><b>为什么 SQL 要按类型拼</b>：五种文章类型的预览数据来自五套不同的扩展表/子表，
 * 早先的实现用一条固定 SQL 无条件 join 全部（4 个扩展表 + 3 个 LATERAL + 1 个 stat = 8 个 join）。
 * 频道页按 {@code article_type} 筛选时，其中 6 个 join 对该类型恒为 NULL 却照样要付代价——
 * 而付的是**规划**成本，不是执行成本，也就是说数据量再小也省不掉：</p>
 *
 * <pre>
 *   8-join（筛 VIDEO）  规划 29ms / 执行 0.3ms
 *   2-join（仅 VIDEO）  规划 13ms / 执行 0.2ms
 *   1-join（纯基线）    规划 11ms / 执行 0.13ms
 * </pre>
 *
 * <p>所以这里按类型只拼该类型需要的 join。混合 feed（{@code type == null}，即首页）
 * 无法裁剪，仍走全量形态。</p>
 *
 * <p><b>与 {@link #mapRow} 的契约</b>：{@code mapRow} 按行的 {@code article_type} 分支读取
 * 预览列，所以类型筛选下的结果集只会走到对应那一个分支、只读该分支的列。新增类型时
 * 必须同时在 {@link Projection#of} 里登记投影，否则运行期会因缺列抛 SQLException——
 * 这是有意的：缺列会立刻炸，而不是静默返回空预览。</p>
 */
@Repository
public class JdbcContentFeedReader implements ContentFeedReader {

    private static final String SELECT_HEAD = """
            SELECT a.id, a.author_id, a.article_type, a.title, a.summary, a.published_at,
                   COALESCE(s.view_count, 0) AS view_count,
                   COALESCE(s.like_count, 0) AS like_count,
                   COALESCE(s.comment_count, 0) AS comment_count,
                   COALESCE(s.favorite_count, 0) AS favorite_count,
            """;

    private static final String FROM_BASE = """
            FROM content.article a
            LEFT JOIN content.article_stat s ON s.article_id = a.id
            """;

    /** 分级条件恒在（ADULT 上限时四个值全在集合里）：SQL 形态统一，测试矩阵才盖得住。 */
    private static final String WHERE_PUBLIC = """
            WHERE a.status = 'PUBLISHED'
              AND a.visibility = 'PUBLIC'
              AND a.deleted_at IS NULL
              AND a.content_rating IN (:viewerRatings)
            """;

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

    public JdbcContentFeedReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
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

        String toSql() {
            return SELECT_HEAD
                    + "       " + cover + " AS effective_cover_asset_id,\n"
                    + "       " + previewColumns + "\n"
                    + FROM_BASE
                    + joins
                    + WHERE_PUBLIC;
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
        StringBuilder sql = new StringBuilder(Projection.of(request.type()).toSql());
        if (request.type() != null) {
            sql.append(" AND a.article_type = :articleType ");
            parameters.addValue("articleType", request.type().name());
        }
        if (!request.termIds().isEmpty()) {
            sql.append(" AND EXISTS (SELECT 1 FROM content.article_taxonomy atx"
                    + " WHERE atx.article_id = a.id AND atx.term_id IN (:termIds)) ");
            parameters.addValue("termIds", request.termIds());
        }
        if (request.cursor() != null) {
            parameters.addValue("cursorId", request.cursor().id());
            if (request.sort() == FeedSort.POPULAR) {
                sql.append("""
                         AND (
                             COALESCE(s.view_count, 0) < :cursorViews
                             OR (COALESCE(s.view_count, 0) = :cursorViews AND a.id < :cursorId)
                         )
                        """);
                parameters.addValue("cursorViews", request.cursor().viewCount());
            } else {
                sql.append("""
                         AND (
                             a.published_at < :cursorPublishedAt
                             OR (a.published_at = :cursorPublishedAt AND a.id < :cursorId)
                         )
                        """);
                parameters.addValue("cursorPublishedAt", OffsetDateTime.ofInstant(
                        request.cursor().publishedAt(), java.time.ZoneOffset.UTC
                ));
            }
        }
        sql.append(request.sort() == FeedSort.POPULAR
                ? " ORDER BY COALESCE(s.view_count, 0) DESC, a.id DESC "
                : " ORDER BY a.published_at DESC, a.id DESC ");
        sql.append(" LIMIT :limit ");

        List<MutableFeedRow> rows = jdbc.query(sql.toString(), parameters, this::mapRow);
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
        return rows.stream().map(row -> row.toFeedRow(tags.getOrDefault(row.id(), List.of()))).toList();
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
                rs.getLong("favorite_count"), preview
        );
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private record MutableFeedRow(
            long id, long authorId, ArticleType type, String title, String summary, Long coverAssetId,
            java.time.Instant publishedAt, long viewCount, long likeCount, long commentCount,
            long favoriteCount, PreviewData preview
    ) {
        FeedRow toFeedRow(List<String> tags) {
            return new FeedRow(id, authorId, type, title, summary, coverAssetId, publishedAt,
                    viewCount, likeCount, commentCount, favoriteCount, tags, preview);
        }
    }
}
