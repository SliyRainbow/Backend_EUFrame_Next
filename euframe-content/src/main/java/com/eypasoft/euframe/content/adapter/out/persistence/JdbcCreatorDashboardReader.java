package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageWindow;

import com.eypasoft.euframe.common.model.PageResult;

import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase.WorkSort;
import com.eypasoft.euframe.content.application.port.out.CreatorDashboardReader;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcCreatorDashboardReader implements CreatorDashboardReader {
    private static final String ITEM_SELECT = """
            SELECT a.id, a.article_type, a.status, a.title, a.summary, a.updated_at, a.created_at, a.version,
                   revision.status AS revision_status,
                   COALESCE(s.view_count, 0) AS view_count,
                   COALESCE(s.like_count, 0) AS like_count,
                   COALESCE(s.comment_count, 0) AS comment_count,
                   COALESCE(s.favorite_count, 0) AS favorite_count
            FROM content.article a
            LEFT JOIN content.article_stat s ON s.article_id = a.id
            LEFT JOIN content.article_revision revision ON revision.article_id = a.id
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcCreatorDashboardReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<ArticleStatus, Long> statusCounts(long ownerId) {
        Map<ArticleStatus, Long> counts = new EnumMap<>(ArticleStatus.class);
        jdbc.query("""
                SELECT status, COUNT(*) AS item_count
                FROM content.article
                WHERE author_id = :ownerId AND deleted_at IS NULL
                GROUP BY status
                """, Map.of("ownerId", ownerId), rs -> {
            counts.put(ArticleStatus.valueOf(rs.getString("status")), rs.getLong("item_count"));
        });
        return counts;
    }

    @Override
    public Map<ArticleType, Long> publishedByType(long ownerId) {
        Map<ArticleType, Long> counts = new EnumMap<>(ArticleType.class);
        jdbc.query("""
                SELECT article_type, COUNT(*) AS item_count
                FROM content.article
                WHERE author_id = :ownerId AND status = 'PUBLISHED' AND deleted_at IS NULL
                GROUP BY article_type
                """, Map.of("ownerId", ownerId), rs -> {
            counts.put(ArticleType.valueOf(rs.getString("article_type")), rs.getLong("item_count"));
        });
        return counts;
    }

    @Override
    public CreatorDashboardView.Totals totals(long ownerId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(s.view_count), 0) AS total_views,
                       COALESCE(SUM(s.like_count), 0) AS total_likes,
                       COALESCE(SUM(s.comment_count), 0) AS total_comments,
                       COALESCE(SUM(s.favorite_count), 0) AS total_favorites,
                       COUNT(*) AS total_works
                FROM content.article a
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                WHERE a.author_id = :ownerId AND a.deleted_at IS NULL
                """, Map.of("ownerId", ownerId), (rs, rowNumber) -> new CreatorDashboardView.Totals(
                rs.getLong("total_views"), rs.getLong("total_likes"), rs.getLong("total_comments"),
                rs.getLong("total_favorites"), rs.getLong("total_works")));
    }

    @Override
    public List<CreatorDashboardView.Item> pendingItems(long ownerId, int limit) {
        return jdbc.query(ITEM_SELECT + """
                WHERE a.author_id = :ownerId
                  AND (a.status IN ('REJECTED', 'DRAFT', 'IN_REVIEW') OR revision.status IS NOT NULL)
                  AND a.deleted_at IS NULL
                ORDER BY CASE WHEN a.status = 'REJECTED' OR revision.status = 'REJECTED' THEN 0 ELSE 1 END,
                         a.updated_at DESC, a.id DESC
                LIMIT :limit
                """, ownerLimit(ownerId, limit), this::mapItem);
    }

    @Override
    public List<CreatorDashboardView.Item> recentItems(long ownerId, int limit) {
        return jdbc.query(ITEM_SELECT + """
                WHERE a.author_id = :ownerId AND a.deleted_at IS NULL
                ORDER BY a.updated_at DESC, a.id DESC
                LIMIT :limit
                """, ownerLimit(ownerId, limit), this::mapItem);
    }

    @Override
    public List<CreatorDashboardView.Item> topItems(long ownerId, int limit) {
        return jdbc.query(ITEM_SELECT + """
                WHERE a.author_id = :ownerId AND a.status = 'PUBLISHED' AND a.deleted_at IS NULL
                ORDER BY COALESCE(s.view_count, 0) DESC, COALESCE(s.like_count, 0) DESC, a.id DESC
                LIMIT :limit
                """, ownerLimit(ownerId, limit), this::mapItem);
    }

    @Override
    public PageResult<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            WorkSort sort,
            PageWindow pageable
    ) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        StringBuilder predicate = new StringBuilder(" a.author_id = :ownerId AND a.deleted_at IS NULL ");
        if (type != null) {
            predicate.append(" AND a.article_type = :type ");
            parameters.addValue("type", type.name());
        }
        if (status != null) {
            predicate.append(" AND a.status = :status ");
            parameters.addValue("status", status.name());
        }
        String order = switch (sort) {
            case VIEWS -> " COALESCE(s.view_count, 0) DESC, a.id DESC ";
            case LIKES -> " COALESCE(s.like_count, 0) DESC, a.id DESC ";
            case UPDATED -> " a.updated_at DESC, a.id DESC ";
        };
        List<CreatorDashboardView.Item> items = jdbc.query(
                ITEM_SELECT + " WHERE " + predicate + " ORDER BY " + order + " LIMIT :limit OFFSET :offset ",
                parameters, this::mapItem);
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM content.article a WHERE " + predicate, parameters, Long.class);
        return PageResult.of(items, pageable, total == null ? 0L : total);
    }

    private CreatorDashboardView.Item mapItem(ResultSet rs, int rowNumber) throws SQLException {
        return new CreatorDashboardView.Item(
                Long.toString(rs.getLong("id")), rs.getString("article_type"), rs.getString("status"),
                rs.getString("title"), rs.getString("summary"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getLong("view_count"), rs.getLong("like_count"), rs.getLong("comment_count"),
                rs.getLong("favorite_count"), rs.getLong("version"), rs.getString("revision_status"));
    }

    private static MapSqlParameterSource ownerLimit(long ownerId, int limit) {
        return new MapSqlParameterSource().addValue("ownerId", ownerId).addValue("limit", limit);
    }
}
