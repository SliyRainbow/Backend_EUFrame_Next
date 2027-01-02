package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageWindow;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;

import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase.WorkSort;
import com.eypasoft.euframe.content.application.port.out.CreatorDashboardReader;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcCreatorDashboardReader implements CreatorDashboardReader {
    private static final String SUMMARY_SQL = """
            SELECT a.status,
                   a.article_type,
                   COUNT(*) AS item_count,
                   COALESCE(SUM(s.view_count), 0) AS total_views,
                   COALESCE(SUM(s.like_count), 0) AS total_likes,
                   COALESCE(SUM(s.comment_count), 0) AS total_comments,
                   COALESCE(SUM(s.favorite_count), 0) AS total_favorites
            FROM content.article a
            LEFT JOIN content.article_stat s ON s.article_id = a.id
            WHERE a.author_id = :ownerId AND a.deleted_at IS NULL
            GROUP BY a.status, a.article_type
            """;

    private static final String FALLBACK_COVERS_CTE_SQL = """
            fallback_covers AS (
                (
                    SELECT DISTINCT ON (e.article_id) e.article_id, e.poster_asset_id AS cover_asset_id
                    FROM content.video_episode e
                    INNER JOIN missing_cover_articles m ON m.id = e.article_id AND m.article_type = 'VIDEO'
                    ORDER BY e.article_id, e.position, e.id
                )
                UNION ALL
                (
                    SELECT DISTINCT ON (t.article_id) t.article_id, t.cover_asset_id AS cover_asset_id
                    FROM content.music_track t
                    INNER JOIN missing_cover_articles m ON m.id = t.article_id AND m.article_type = 'MUSIC'
                    ORDER BY t.article_id, t.position, t.id
                )
                UNION ALL
                (
                    SELECT DISTINCT ON (i.article_id) i.article_id,
                           COALESCE(i.thumbnail_asset_id, i.image_asset_id) AS cover_asset_id
                    FROM content.gallery_image i
                    INNER JOIN missing_cover_articles m ON m.id = i.article_id AND m.article_type = 'GALLERY'
                    ORDER BY i.article_id, i.position, i.id
                )
            )""";

    private static final String DASHBOARD_ITEMS_SQL = """
            WITH published_articles AS MATERIALIZED (
                SELECT a.id, a.updated_at
                FROM content.article a
                WHERE a.author_id = :ownerId
                  AND a.status = 'PUBLISHED'
                  AND a.deleted_at IS NULL
            ),
            author_revisions AS MATERIALIZED (
                SELECT p.id AS article_id, r.status AS revision_status, p.updated_at
                FROM published_articles p
                INNER JOIN content.article_revision r ON r.article_id = p.id
            ),
            pending_candidates AS (
                SELECT p.id, p.pending_priority
                FROM (
                    (
                        SELECT a.id, 0 AS pending_priority, a.updated_at
                        FROM content.article a
                        WHERE a.author_id = :ownerId
                          AND a.status = 'REJECTED'
                          AND a.deleted_at IS NULL
                        ORDER BY a.updated_at DESC, a.id DESC
                        LIMIT :pendingLimit
                    )
                    UNION
                    (
                        SELECT a.id, 1 AS pending_priority, a.updated_at
                        FROM content.article a
                        WHERE a.author_id = :ownerId
                          AND a.status = 'DRAFT'
                          AND a.deleted_at IS NULL
                        ORDER BY a.updated_at DESC, a.id DESC
                        LIMIT :pendingLimit
                    )
                    UNION
                    (
                        SELECT a.id, 1 AS pending_priority, a.updated_at
                        FROM content.article a
                        WHERE a.author_id = :ownerId
                          AND a.status = 'IN_REVIEW'
                          AND a.deleted_at IS NULL
                        ORDER BY a.updated_at DESC, a.id DESC
                        LIMIT :pendingLimit
                    )
                    UNION
                    (
                        SELECT r.article_id AS id,
                               CASE WHEN r.revision_status = 'REJECTED' THEN 0 ELSE 1 END AS pending_priority,
                               r.updated_at
                        FROM author_revisions r
                    )
                ) p
                ORDER BY p.pending_priority ASC, p.updated_at DESC, p.id DESC
                LIMIT :pendingLimit
            ),
            recent_candidates AS (
                SELECT a.id
                FROM content.article a
                WHERE a.author_id = :ownerId
                  AND a.deleted_at IS NULL
                ORDER BY a.updated_at DESC, a.id DESC
                LIMIT :recentLimit
            ),
            stat_targets AS (
                SELECT all_ids.id, bool_or(all_ids.is_published) AS is_published
                FROM (
                    SELECT p.id, TRUE AS is_published FROM published_articles p
                    UNION ALL
                    SELECT p.id, FALSE AS is_published FROM pending_candidates p
                    UNION ALL
                    SELECT r.id, FALSE AS is_published FROM recent_candidates r
                ) all_ids
                GROUP BY all_ids.id
            ),
            article_stats AS MATERIALIZED (
                SELECT t.id AS article_id,
                       t.is_published,
                       COALESCE(s.view_count, 0) AS view_count,
                       COALESCE(s.like_count, 0) AS like_count,
                       COALESCE(s.comment_count, 0) AS comment_count,
                       COALESCE(s.favorite_count, 0) AS favorite_count
                FROM stat_targets t
                LEFT JOIN content.article_stat s ON s.article_id = t.id
            ),
            top_candidates AS (
                SELECT s.article_id AS id
                FROM article_stats s
                WHERE s.is_published
                ORDER BY s.view_count DESC, s.like_count DESC, s.article_id DESC
                LIMIT :topLimit
            ),
            candidates AS MATERIALIZED (
                SELECT 'PENDING' AS section, id, pending_priority FROM pending_candidates
                UNION ALL
                SELECT 'RECENT' AS section, id, 0 AS pending_priority FROM recent_candidates
                UNION ALL
                SELECT 'TOP' AS section, id, 0 AS pending_priority FROM top_candidates
            ),
            candidate_articles AS MATERIALIZED (
                SELECT a.id, a.article_type, a.status, a.title, a.summary, a.cover_asset_id,
                       a.updated_at, a.created_at, a.version
                FROM content.article a
                WHERE a.id IN (SELECT DISTINCT c.id FROM candidates c)
            ),
            missing_cover_articles AS (
                SELECT a.id, a.article_type
                FROM candidate_articles a
                WHERE a.cover_asset_id IS NULL
                  AND a.article_type IN ('VIDEO', 'MUSIC', 'GALLERY')
            ),
            %s
            SELECT c.section, a.id, a.article_type, a.status, a.title, a.summary,
                   COALESCE(a.cover_asset_id, fc.cover_asset_id) AS effective_cover_asset_id,
                   a.updated_at, a.created_at, a.version,
                   rev.revision_status,
                   COALESCE(s.view_count, 0) AS view_count,
                   COALESCE(s.like_count, 0) AS like_count,
                   COALESCE(s.comment_count, 0) AS comment_count,
                   COALESCE(s.favorite_count, 0) AS favorite_count
            FROM candidates c
            INNER JOIN candidate_articles a ON a.id = c.id
            LEFT JOIN article_stats s ON s.article_id = c.id
            LEFT JOIN author_revisions rev ON rev.article_id = c.id
            LEFT JOIN fallback_covers fc ON fc.article_id = c.id
            ORDER BY CASE c.section WHEN 'PENDING' THEN 0 WHEN 'RECENT' THEN 1 ELSE 2 END,
                     CASE WHEN c.section = 'PENDING' THEN c.pending_priority ELSE 0 END ASC,
                     CASE WHEN c.section = 'TOP' THEN COALESCE(s.view_count, 0) ELSE 0 END DESC,
                     CASE WHEN c.section = 'TOP' THEN COALESCE(s.like_count, 0) ELSE 0 END DESC,
                     CASE WHEN c.section IN ('PENDING', 'RECENT') THEN a.updated_at END DESC,
                     a.id DESC
            """.formatted(FALLBACK_COVERS_CTE_SQL);

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcCreatorDashboardReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public DashboardSummary summary(long ownerId) {
        Map<ArticleStatus, Long> statusCounts = new EnumMap<>(ArticleStatus.class);
        Map<ArticleType, Long> publishedByType = new EnumMap<>(ArticleType.class);
        long[] totals = new long[5];

        jdbc.query(SUMMARY_SQL, Map.of("ownerId", ownerId), rs -> {
            ArticleStatus status = ArticleStatus.valueOf(rs.getString("status"));
            ArticleType type = ArticleType.valueOf(rs.getString("article_type"));
            long itemCount = rs.getLong("item_count");

            statusCounts.merge(status, itemCount, Long::sum);
            if (status == ArticleStatus.PUBLISHED) {
                publishedByType.merge(type, itemCount, Long::sum);
            }
            totals[0] += rs.getLong("total_views");
            totals[1] += rs.getLong("total_likes");
            totals[2] += rs.getLong("total_comments");
            totals[3] += rs.getLong("total_favorites");
            totals[4] += itemCount;
        });

        return new DashboardSummary(
                statusCounts,
                publishedByType,
                new CreatorDashboardView.Totals(totals[0], totals[1], totals[2], totals[3], totals[4])
        );
    }

    @Override
    public DashboardItems dashboardItems(long ownerId, int pendingLimit, int recentLimit, int topLimit) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("pendingLimit", pendingLimit)
                .addValue("recentLimit", recentLimit)
                .addValue("topLimit", topLimit);

        List<CreatorDashboardView.Item> pending = new ArrayList<>();
        List<CreatorDashboardView.Item> recent = new ArrayList<>();
        List<CreatorDashboardView.Item> top = new ArrayList<>();

        jdbc.query(DASHBOARD_ITEMS_SQL, parameters, rs -> {
            String section = rs.getString("section");
            CreatorDashboardView.Item item = mapItem(rs);
            switch (section) {
                case "PENDING" -> pending.add(item);
                case "RECENT" -> recent.add(item);
                case "TOP" -> top.add(item);
                default -> throw new IllegalStateException("Unexpected creator dashboard section: " + section);
            }
        });

        return new DashboardItems(pending, recent, top);
    }

    @Override
    public PageResult<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            String keyword,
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
        if (keyword != null && !keyword.isBlank()) {
            predicate.append(" AND (a.title ILIKE :keywordPattern ESCAPE '\\' ")
                    .append("OR a.summary ILIKE :keywordPattern ESCAPE '\\') ");
            parameters.addValue("keywordPattern",
                    "%" + SqlLikePatterns.escape(keyword.trim()) + "%");
        }
        List<CreatorDashboardView.Item> items = queryWorksPage(predicate.toString(), sort, parameters);
        long total;
        if (pageable.offset() == 0 && items.size() < pageable.size()) {
            total = items.size();
        } else {
            Long count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM content.article a WHERE " + predicate, parameters, Long.class);
            total = count == null ? 0L : count;
        }
        return PageResult.of(items, pageable, total);
    }

    private List<CreatorDashboardView.Item> queryWorksPage(
            String whereClause,
            WorkSort sort,
            MapSqlParameterSource parameters
    ) {
        String sql;
        if (sort == WorkSort.UPDATED) {
            sql = """
                    WITH page_articles AS MATERIALIZED (
                        SELECT a.id, a.article_type, a.status, a.title, a.summary, a.cover_asset_id,
                               a.updated_at, a.created_at, a.version
                        FROM content.article a
                        WHERE %s
                        ORDER BY a.updated_at DESC, a.id DESC
                        LIMIT :limit OFFSET :offset
                    ),
                    missing_cover_articles AS (
                        SELECT a.id, a.article_type
                        FROM page_articles a
                        WHERE a.cover_asset_id IS NULL
                          AND a.article_type IN ('VIDEO', 'MUSIC', 'GALLERY')
                    ),
                    %s
                    SELECT a.id, a.article_type, a.status, a.title, a.summary,
                           COALESCE(a.cover_asset_id, fc.cover_asset_id) AS effective_cover_asset_id,
                           a.updated_at, a.created_at, a.version,
                           revision.status AS revision_status,
                           COALESCE(s.view_count, 0) AS view_count,
                           COALESCE(s.like_count, 0) AS like_count,
                           COALESCE(s.comment_count, 0) AS comment_count,
                           COALESCE(s.favorite_count, 0) AS favorite_count
                    FROM page_articles a
                    LEFT JOIN content.article_stat s ON s.article_id = a.id
                    LEFT JOIN content.article_revision revision ON revision.article_id = a.id
                    LEFT JOIN fallback_covers fc ON fc.article_id = a.id
                    ORDER BY a.updated_at DESC, a.id DESC
                    """.formatted(whereClause, FALLBACK_COVERS_CTE_SQL);
        } else {
            String innerOrder = sort == WorkSort.VIEWS
                    ? " COALESCE(s.view_count, 0) DESC, a.id DESC "
                    : " COALESCE(s.like_count, 0) DESC, a.id DESC ";
            String outerOrder = sort == WorkSort.VIEWS
                    ? " a.view_count DESC, a.id DESC "
                    : " a.like_count DESC, a.id DESC ";
            sql = """
                    WITH page_articles AS MATERIALIZED (
                        SELECT a.id, a.article_type, a.status, a.title, a.summary, a.cover_asset_id,
                               a.updated_at, a.created_at, a.version,
                               COALESCE(s.view_count, 0) AS view_count,
                               COALESCE(s.like_count, 0) AS like_count,
                               COALESCE(s.comment_count, 0) AS comment_count,
                               COALESCE(s.favorite_count, 0) AS favorite_count
                        FROM content.article a
                        LEFT JOIN content.article_stat s ON s.article_id = a.id
                        WHERE %s
                        ORDER BY %s
                        LIMIT :limit OFFSET :offset
                    ),
                    missing_cover_articles AS (
                        SELECT a.id, a.article_type
                        FROM page_articles a
                        WHERE a.cover_asset_id IS NULL
                          AND a.article_type IN ('VIDEO', 'MUSIC', 'GALLERY')
                    ),
                    %s
                    SELECT a.id, a.article_type, a.status, a.title, a.summary,
                           COALESCE(a.cover_asset_id, fc.cover_asset_id) AS effective_cover_asset_id,
                           a.updated_at, a.created_at, a.version,
                           revision.status AS revision_status,
                           a.view_count, a.like_count, a.comment_count, a.favorite_count
                    FROM page_articles a
                    LEFT JOIN content.article_revision revision ON revision.article_id = a.id
                    LEFT JOIN fallback_covers fc ON fc.article_id = a.id
                    ORDER BY %s
                    """.formatted(whereClause, innerOrder, FALLBACK_COVERS_CTE_SQL, outerOrder);
        }
        return jdbc.query(sql, parameters, (rs, rowNumber) -> mapItem(rs));
    }

    private CreatorDashboardView.Item mapItem(ResultSet rs) throws SQLException {
        long coverAssetId = rs.getLong("effective_cover_asset_id");
        String coverUrl = rs.wasNull() || coverAssetId <= 0 ? null : "/api/v1/media/" + coverAssetId + "/content";
        return new CreatorDashboardView.Item(
                Long.toString(rs.getLong("id")), rs.getString("article_type"), rs.getString("status"),
                rs.getString("title"), rs.getString("summary"), coverUrl,
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getLong("view_count"), rs.getLong("like_count"), rs.getLong("comment_count"),
                rs.getLong("favorite_count"), rs.getLong("version"), rs.getString("revision_status"));
    }
}
