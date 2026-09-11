package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;

@Repository
public class JdbcContentSearchReader implements ContentSearchReader {
    /** 建议列表也走这条谓词：标题本身就可能是分级内容的泄露面。 */
    private static final String PUBLIC_PREDICATE = """
            a.status = 'PUBLISHED'
            AND a.visibility = 'PUBLIC'
            AND a.deleted_at IS NULL
            AND a.content_rating IN (:viewerRatings)
            AND (
                a.search_vector @@ websearch_to_tsquery('simple', :query)
                OR a.title ILIKE :keyword ESCAPE '\\'
            )
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcContentSearchReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> suggestions(String keyword, int size, ContentRating viewerRating) {
        return jdbc.queryForList("""
                SELECT a.title
                FROM content.article a
                WHERE """ + " " + PUBLIC_PREDICATE + """
                ORDER BY a.published_at DESC, a.id DESC
                LIMIT :limit
                """, new MapSqlParameterSource()
                .addValue("keyword", pattern(keyword))
                .addValue("query", keyword.trim())
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", size), String.class);
    }

    @Override
    public Page<SearchRow> search(String keyword, ArticleType type, Pageable pageable, boolean popularFirst, ContentRating viewerRating) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("keyword", pattern(keyword))
                .addValue("query", keyword.trim())
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String order = popularFirst
                ? " ORDER BY COALESCE(s.like_count, 0) DESC, a.id DESC "
                : " ORDER BY a.published_at DESC, a.id DESC ";
        List<SearchRow> items = jdbc.query("""
                SELECT a.id, a.author_id, a.title, a.summary, a.article_type, a.status, a.content_rating,
                       a.created_at, a.updated_at,
                       COALESCE(s.view_count, 0) AS view_count,
                       COALESCE(s.like_count, 0) AS like_count,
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
                    SELECT poster_asset_id FROM content.video_episode
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) video ON TRUE
                LEFT JOIN LATERAL (
                    SELECT cover_asset_id FROM content.music_track
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) music ON TRUE
                LEFT JOIN LATERAL (
                    SELECT thumbnail_asset_id, image_asset_id FROM content.gallery_image
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) gallery ON TRUE
                LEFT JOIN LATERAL (
                    SELECT array_agg(t.name ORDER BY at.position, t.id) AS names
                    FROM content.article_tag at JOIN content.tag t ON t.id = at.tag_id
                    WHERE at.article_id = a.id
                ) tags ON TRUE
                WHERE """ + " " + PUBLIC_PREDICATE + typePredicate + order + " LIMIT :limit OFFSET :offset ",
                parameters, this::mapRow);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a WHERE "
                + PUBLIC_PREDICATE + typePredicate, parameters, Long.class);
        return new PageImpl<>(items, pageable, total == null ? 0L : total);
    }

    @Override
    public Page<SearchRow> findByAuthor(long authorId, ArticleType type, Pageable pageable, ContentRating viewerRating) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("authorId", authorId)
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String predicate = """
                a.author_id = :authorId
                AND a.status = 'PUBLISHED'
                AND a.visibility = 'PUBLIC'
                AND a.deleted_at IS NULL
                AND a.content_rating IN (:viewerRatings)
                """ + typePredicate;
        List<SearchRow> items = jdbc.query(cardSelect() + " WHERE " + predicate
                + " ORDER BY a.published_at DESC, a.id DESC LIMIT :limit OFFSET :offset ", parameters, this::mapRow);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a WHERE " + predicate,
                parameters, Long.class);
        return new PageImpl<>(items, pageable, total == null ? 0L : total);
    }

    @Override
    public Page<SearchRow> findOwned(long ownerId, ArticleType type, Pageable pageable) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String predicate = """
                a.author_id = :ownerId
                AND a.deleted_at IS NULL
                """ + typePredicate;
        List<SearchRow> items = jdbc.query(cardSelect() + " WHERE " + predicate
                + " ORDER BY a.updated_at DESC, a.id DESC LIMIT :limit OFFSET :offset ", parameters, this::mapRow);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a WHERE " + predicate,
                parameters, Long.class);
        return new PageImpl<>(items, pageable, total == null ? 0L : total);
    }

    @Override
    public Page<SearchRow> findFavorites(long ownerId, Long viewerId, Pageable pageable, ContentRating viewerRating) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("viewerId", viewerId == null ? -1L : viewerId)
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        String joins = """
                JOIN collection.collection_article favorite ON favorite.article_id = a.id
                JOIN collection.user_collection collection ON collection.id = favorite.collection_id
                """;
        // 分级过滤按「查看者」而非收藏夹主人：看自己的收藏夹同样受自己的分级上限约束，
        // 迁移来的历史收藏里可能有如今被标为 ADULT 的文章
        String predicate = """
                collection.owner_id = :ownerId
                AND (collection.visibility = 'PUBLIC' OR collection.owner_id = :viewerId)
                AND a.status = 'PUBLISHED'
                AND (
                    a.visibility = 'PUBLIC'
                    OR (collection.owner_id = :viewerId AND a.visibility = 'UNLISTED')
                )
                AND a.deleted_at IS NULL
                AND a.content_rating IN (:viewerRatings)
                """;
        List<SearchRow> items = jdbc.query(cardSelect() + joins + " WHERE " + predicate
                + " ORDER BY favorite.created_at DESC, a.id DESC LIMIT :limit OFFSET :offset ",
                parameters, this::mapRow);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a " + joins + " WHERE " + predicate,
                parameters, Long.class);
        return new PageImpl<>(items, pageable, total == null ? 0L : total);
    }

    private static String cardSelect() {
        return """
                SELECT a.id, a.author_id, a.title, a.summary, a.article_type, a.status, a.content_rating,
                       a.created_at, a.updated_at,
                       COALESCE(s.view_count, 0) AS view_count,
                       COALESCE(s.like_count, 0) AS like_count,
                       a.cover_asset_id AS effective_cover_asset_id,
                       COALESCE(tags.names, ARRAY[]::VARCHAR[]) AS tags
                FROM content.article a
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                LEFT JOIN LATERAL (
                    SELECT array_agg(t.name ORDER BY at.position, t.id) AS names
                    FROM content.article_tag at JOIN content.tag t ON t.id = at.tag_id
                    WHERE at.article_id = a.id
                ) tags ON TRUE
                """;
    }

    private SearchRow mapRow(ResultSet rs, int rowNumber) throws SQLException {
        return new SearchRow(
                rs.getLong("id"), rs.getLong("author_id"), rs.getString("title"), rs.getString("summary"),
                nullableLong(rs, "effective_cover_asset_id"), ArticleType.valueOf(rs.getString("article_type")),
                ArticleStatus.valueOf(rs.getString("status")),
                ContentRating.valueOf(rs.getString("content_rating")), tags(rs.getArray("tags")),
                rs.getLong("view_count"), rs.getLong("like_count"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant()
        );
    }

    private static List<String> tags(Array array) throws SQLException {
        if (array == null) return List.of();
        Object raw = array.getArray();
        return raw instanceof String[] values ? Arrays.asList(values) : List.of();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static String pattern(String keyword) {
        return "%" + keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /** 上限缺失按最严（GENERAL）处理：门禁的失败方向必须是收紧。 */
    private static List<String> ratingNames(ContentRating viewerRating) {
        return (viewerRating == null ? ContentRating.GENERAL : viewerRating).atMostNames();
    }
}
