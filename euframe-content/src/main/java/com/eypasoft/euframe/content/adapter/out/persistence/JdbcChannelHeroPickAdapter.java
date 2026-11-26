package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase.PickItem;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase.WritePick;
import com.eypasoft.euframe.content.application.port.out.ChannelHeroPickPort;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 分区 Hero 编辑精选的 JDBC 持久化适配器。
 */
@Repository
public class JdbcChannelHeroPickAdapter implements ChannelHeroPickPort {
    private static final String EFFECTIVE_COVER_SQL = """
            COALESCE(a.cover_asset_id,
                CASE a.article_type
                    WHEN 'VIDEO' THEN (
                        SELECT e.poster_asset_id FROM content.video_episode e
                        WHERE e.article_id = a.id ORDER BY e.position, e.id LIMIT 1
                    )
                    WHEN 'MUSIC' THEN (
                        SELECT t.cover_asset_id FROM content.music_track t
                        WHERE t.article_id = a.id ORDER BY t.position, t.id LIMIT 1
                    )
                    WHEN 'GALLERY' THEN (
                        SELECT COALESCE(i.thumbnail_asset_id, i.image_asset_id) FROM content.gallery_image i
                        WHERE i.article_id = a.id ORDER BY i.position, i.id LIMIT 1
                    )
                    ELSE NULL
                END
            )""";

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcChannelHeroPickAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long readChannelVersion(ArticleType type, boolean forUpdate) {
        String sql = "SELECT version FROM content.hero_pick_channel WHERE article_type = :type"
                + (forUpdate ? " FOR UPDATE" : "");
        List<Long> versions = jdbc.queryForList(sql, Map.of("type", type.name()), Long.class);
        if (versions.isEmpty()) {
            throw new IllegalStateException("Missing hero_pick_channel seed row for " + type);
        }
        return versions.getFirst();
    }

    @Override
    public List<PickItem> listPicks(ArticleType type) {
        String sql = """
                SELECT hp.position,
                       a.id AS article_id,
                       a.title,
                       COALESCE(a.summary, '') AS summary,
                       """ + EFFECTIVE_COVER_SQL + """
                        AS effective_cover_asset_id,
                       a.author_id,
                       u.username AS author_username,
                       u.nickname AS author_nickname,
                       a.status,
                       a.visibility,
                       a.content_rating,
                       (""" + ContentVisibilitySql.PUBLIC + """
                       ) AS available,
                       COALESCE(a.editor_recommendation, '') AS recommendation
                FROM content.hero_pick hp
                JOIN content.article a ON a.id = hp.article_id AND a.article_type = hp.article_type
                JOIN identity.user_account u ON u.id = a.author_id
                WHERE hp.article_type = :type AND a.deleted_at IS NULL
                ORDER BY hp.position ASC
                """;
        return jdbc.query(sql, Map.of("type", type.name()), (rs, rowNum) -> {
            long coverId = rs.getLong("effective_cover_asset_id");
            String coverUrl = rs.wasNull() ? null : "/api/content/media-assets/" + coverId + "/content";
            return new PickItem(
                    rs.getInt("position"),
                    Long.toString(rs.getLong("article_id")),
                    rs.getString("title"),
                    rs.getString("summary"),
                    coverUrl,
                    Long.toString(rs.getLong("author_id")),
                    rs.getString("author_username"),
                    rs.getString("author_nickname"),
                    ArticleStatus.valueOf(rs.getString("status")),
                    ArticleVisibility.valueOf(rs.getString("visibility")),
                    ContentRating.valueOf(rs.getString("content_rating")),
                    rs.getBoolean("available"),
                    rs.getString("recommendation")
            );
        });
    }

    @Override
    public Set<Long> currentPickedIds(ArticleType type) {
        List<Long> ids = jdbc.queryForList("""
                SELECT article_id
                FROM content.hero_pick
                WHERE article_type = :type
                ORDER BY position ASC
                """, Map.of("type", type.name()), Long.class);
        return new LinkedHashSet<>(ids);
    }

    @Override
    public Set<Long> publiclyAvailableArticles(ArticleType type, Collection<Long> articleIds) {
        if (articleIds.isEmpty()) {
            return Set.of();
        }
        String sql = "SELECT a.id FROM content.article a WHERE a.article_type = :type AND a.id IN (:ids) AND "
                + ContentVisibilitySql.PUBLIC;
        return new HashSet<>(jdbc.queryForList(
                sql, Map.of("type", type.name(), "ids", articleIds), Long.class
        ));
    }

    @Override
    public Set<Long> existingChannelArticles(ArticleType type, Collection<Long> articleIds) {
        if (articleIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList("""
                SELECT a.id
                FROM content.article a
                WHERE a.article_type = :type AND a.id IN (:ids) AND a.deleted_at IS NULL
                """, Map.of("type", type.name(), "ids", articleIds), Long.class));
    }

    @Override
    public void replaceChannelPicks(
            ArticleType type, List<WritePick> picks, Collection<Long> removedIds, long editorId
    ) {
        jdbc.update("DELETE FROM content.hero_pick WHERE article_type = :type", Map.of("type", type.name()));

        if (!removedIds.isEmpty()) {
            jdbc.update("""
                    UPDATE content.article
                    SET editor_recommendation = NULL,
                        editor_recommendation_by = :editorId,
                        editor_recommendation_at = CURRENT_TIMESTAMP
                    WHERE id IN (:removedIds) AND editor_recommendation IS NOT NULL
                    """, Map.of("removedIds", removedIds, "editorId", editorId));
        }

        for (int index = 0; index < picks.size(); index++) {
            WritePick pick = picks.get(index);
            int position = index + 1;
            jdbc.update("""
                    INSERT INTO content.hero_pick (
                        article_type, position, article_id, updated_by, created_at, updated_at
                    ) VALUES (
                        :type, :position, :articleId, :editorId, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                    )
                    """, new MapSqlParameterSource()
                    .addValue("type", type.name())
                    .addValue("position", position)
                    .addValue("articleId", pick.articleId())
                    .addValue("editorId", editorId));

            jdbc.update("""
                    UPDATE content.article
                    SET editor_recommendation = NULLIF(:recommendation, ''),
                        editor_recommendation_by = :editorId,
                        editor_recommendation_at = CURRENT_TIMESTAMP
                    WHERE id = :articleId
                      AND editor_recommendation IS DISTINCT FROM NULLIF(:recommendation, '')
                    """, new MapSqlParameterSource()
                    .addValue("articleId", pick.articleId())
                    .addValue("recommendation", pick.recommendation())
                    .addValue("editorId", editorId));
        }

        jdbc.update("""
                UPDATE content.hero_pick_channel
                SET version = version + 1,
                    updated_by = :editorId,
                    updated_at = CURRENT_TIMESTAMP
                WHERE article_type = :type
                """, Map.of("type", type.name(), "editorId", editorId));
    }
}
