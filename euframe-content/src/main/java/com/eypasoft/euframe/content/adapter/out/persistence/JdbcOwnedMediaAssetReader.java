package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.api.ForumImageCatalog;
import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Repository
public class JdbcOwnedMediaAssetReader implements OwnedMediaAssetReader {
    private static final String BASE_COLUMNS = """
            SELECT asset.id, asset.original_filename, asset.media_kind, asset.mime_type, asset.byte_size,
                   asset.width, asset.height, asset.duration_ms, asset.status, asset.created_at, %s AS in_use,
            """.formatted(MediaAssetUsageSql.IN_USE);

    private static final String PUBLIC_IMAGE = """
            asset.status = 'READY' AND asset.media_kind = 'IMAGE' AND asset.publicly_readable
            AND lower(asset.mime_type) LIKE 'image/%' AND lower(asset.mime_type) <> 'image/svg+xml'
            """;

    private static final String USED_IN_SCOPED_ARTICLE = """
            (EXISTS (SELECT 1 FROM content.article_media am
                     WHERE am.article_id = :scopedArticleId AND am.asset_id = asset.id)
             OR EXISTS (SELECT 1 FROM content.article_revision_media arm
                        WHERE arm.article_id = :scopedArticleId AND arm.asset_id = asset.id))
            """;

    /**
     * 审核员读取原作者媒体库时的作品级隔离边界：
     * 保留当前稿件（含待审修订稿）已关联的资产，或原作者上传的作品级素材；
     * 严格排除公开/私有站内小图（头像、横幅、个人主题背景、帖子评论配图）、商城与文档资源，
     * 以及被原作者其他未公开草稿（DRAFT）或私密稿件（PRIVATE）占用的资产。
     */
    private static final String AUTHOR_WORK_ISOLATION = """
            AND (
                %s
                OR (
                    NOT asset.publicly_readable
                    AND NOT EXISTS (
                        SELECT 1 FROM content.media_upload_session mus
                        WHERE mus.owner_id = asset.owner_id
                          AND mus.asset_id = asset.id
                          AND mus.purpose <> 'WORK'
                    )
                    AND NOT EXISTS (SELECT 1 FROM content.site_media_reference ref WHERE ref.asset_id = asset.id)
                    AND NOT EXISTS (SELECT 1 FROM commerce.product_media_asset pma WHERE pma.asset_id = asset.id)
                    AND NOT EXISTS (SELECT 1 FROM commerce.product_description_image pdi WHERE pdi.asset_id = asset.id)
                    AND NOT EXISTS (SELECT 1 FROM content.document_image di WHERE di.asset_id = asset.id)
                    AND NOT EXISTS (
                        SELECT 1 FROM content.article_media other_am
                        JOIN content.article other_a ON other_a.id = other_am.article_id
                        WHERE other_am.asset_id = asset.id
                          AND other_am.article_id <> :scopedArticleId
                          AND (other_a.visibility = 'PRIVATE' OR other_a.status = 'DRAFT')
                    )
                    AND NOT EXISTS (
                        SELECT 1 FROM content.article_revision_media other_arm
                        JOIN content.article_revision other_rev ON other_rev.article_id = other_arm.article_id
                        WHERE other_arm.asset_id = asset.id
                          AND other_arm.article_id <> :scopedArticleId
                          AND other_rev.status = 'DRAFT'
                    )
                )
            )
            """.formatted(USED_IN_SCOPED_ARTICLE);

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcOwnedMediaAssetReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<SummaryRow> findOwned(Query query) {
        boolean hasScopedArticle = query.scopedArticleId() != null && query.scopedArticleId() > 0;
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", query.ownerId())
                .addValue("status", query.status().name())
                .addValue("limit", query.limit());
        if (hasScopedArticle) {
            parameters.addValue("scopedArticleId", query.scopedArticleId());
        }

        StringBuilder sql = new StringBuilder(BASE_COLUMNS)
                .append(hasScopedArticle ? USED_IN_SCOPED_ARTICLE : "false")
                .append(" AS used_in_article FROM content.media_asset asset ")
                .append(" WHERE asset.owner_id = :ownerId AND asset.status = :status ");

        List<MediaKind> kinds = query.kinds();
        if (kinds.size() == 1) {
            sql.append(" AND asset.media_kind = :kind ");
            parameters.addValue("kind", kinds.getFirst().name());
        } else if (kinds.size() > 1) {
            sql.append(" AND asset.media_kind IN (:kinds) ");
            parameters.addValue("kinds", kinds.stream().map(Enum::name).distinct().toList());
        }

        if (query.authorWorkOnly() && hasScopedArticle) {
            sql.append(' ').append(AUTHOR_WORK_ISOLATION).append(' ');
        }
        return fetchPage(sql, parameters, query.keyword(), query.cursor());
    }

    @Override
    public List<SummaryRow> findTopicImages(long topicId, long operatorId, ForumImageCatalog.Scope scope,
                                            String keyword, Cursor cursor, int limit) {
        MapSqlParameterSource parameters = new MapSqlParameterSource("limit", limit);
        StringBuilder sql = new StringBuilder(BASE_COLUMNS)
                .append(" false AS used_in_article FROM content.media_asset asset WHERE ").append(PUBLIC_IMAGE);
        switch (scope) {
            case SELF -> {
                sql.append(" AND asset.owner_id = :operatorId ");
                parameters.addValue("operatorId", operatorId);
            }
            case TOPIC -> {
                sql.append("""
                        AND EXISTS (SELECT 1 FROM content.site_media_reference ref
                                    WHERE ref.source_kind = 'forum.topic' AND ref.source_id = :topicId
                                      AND ref.asset_id = asset.id)
                        """);
                parameters.addValue("topicId", Long.toString(topicId));
            }
        }
        return fetchPage(sql, parameters, keyword, cursor);
    }

    @Override
    public int lockPublicImages(long ownerId, Collection<Long> assetIds) {
        if (assetIds.isEmpty()) return 0;
        String sql = """
                SELECT asset.id FROM content.media_asset asset
                WHERE asset.owner_id = :ownerId AND asset.id IN (:ids) AND %s
                ORDER BY asset.id FOR SHARE
                """.formatted(PUBLIC_IMAGE);
        return jdbc.queryForList(sql, Map.of("ownerId", ownerId, "ids", assetIds), Long.class).size();
    }

    private List<SummaryRow> fetchPage(StringBuilder sql, MapSqlParameterSource parameters,
                                       String keyword, Cursor cursor) {
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND LOWER(COALESCE(asset.original_filename, '')) LIKE :keywordPattern ESCAPE '!' ");
            parameters.addValue("keywordPattern", "%" + escapeLike(keyword.trim().toLowerCase(Locale.ROOT)) + "%");
        }
        if (cursor != null) {
            sql.append(" AND (asset.created_at, asset.id) < (:cursorCreatedAt, :cursorId) ");
            parameters.addValue("cursorCreatedAt", OffsetDateTime.ofInstant(cursor.createdAt(), ZoneOffset.UTC));
            parameters.addValue("cursorId", cursor.id());
        }
        sql.append(" ORDER BY asset.created_at DESC, asset.id DESC LIMIT :limit ");
        return jdbc.query(sql.toString(), parameters, this::mapSummary);
    }

    @Override
    public Map<Long, SummaryRow> findOwnedByIds(long ownerId, Collection<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) return Map.of();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("ids", assetIds);
        String sql = BASE_COLUMNS + " false AS used_in_article FROM content.media_asset asset "
                + " WHERE asset.owner_id = :ownerId AND asset.id IN (:ids)";
        Map<Long, SummaryRow> result = new LinkedHashMap<>();
        for (SummaryRow row : jdbc.query(sql, parameters, this::mapSummary)) {
            result.put(row.id(), row);
        }
        return Map.copyOf(result);
    }

    static String escapeLike(String raw) {
        StringBuilder escaped = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '!' || ch == '%' || ch == '_') {
                escaped.append('!');
            }
            escaped.append(ch);
        }
        return escaped.toString();
    }

    private SummaryRow mapSummary(ResultSet rs, int rowNumber) throws SQLException {
        return new SummaryRow(
                rs.getLong("id"),
                rs.getString("original_filename"),
                MediaKind.valueOf(rs.getString("media_kind")),
                rs.getString("mime_type"),
                rs.getLong("byte_size"),
                nullableInteger(rs, "width"),
                nullableInteger(rs, "height"),
                nullableLong(rs, "duration_ms"),
                MediaAssetStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getBoolean("in_use"),
                rs.getBoolean("used_in_article"));
    }

    private static Integer nullableInteger(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
