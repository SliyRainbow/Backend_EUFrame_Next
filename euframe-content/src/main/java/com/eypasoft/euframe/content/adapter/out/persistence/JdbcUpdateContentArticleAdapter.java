package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Repository
public class JdbcUpdateContentArticleAdapter implements UpdateContentArticlePort {

    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcContentArticleAggregateWriter aggregateWriter;

    public JdbcUpdateContentArticleAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.aggregateWriter = new JdbcContentArticleAggregateWriter(jdbc);
    }

    @Override
    public Optional<ArticleEditState> findState(long articleId) {
        // 正文为空的章节只在编辑小说时有，其它品类这条子查询按 article_id 索引命中零行
        return jdbc.query("""
                SELECT a.id, a.author_id, a.article_type, a.status, a.published_at, a.version,
                       EXISTS (SELECT 1 FROM content.article_revision revision WHERE revision.article_id = a.id) AS has_revision,
                       ARRAY(
                           SELECT chapter.id FROM content.literature_chapter chapter
                           WHERE chapter.article_id = a.id AND chapter.word_count = 0
                             AND NOT EXISTS (
                                 SELECT 1 FROM content.literature_chapter_image image WHERE image.chapter_id = chapter.id
                             )
                       ) AS blank_chapter_ids,
                       ARRAY(
                           SELECT asset_id FROM content.article_download WHERE article_id = a.id
                           UNION
                           SELECT asset_id FROM content.article_media WHERE article_id = a.id
                       ) AS download_asset_ids
                FROM content.article a
                WHERE a.id = :articleId AND a.deleted_at IS NULL
                """, Map.of("articleId", articleId), (rs, rowNumber) -> new ArticleEditState(
                rs.getLong("id"), rs.getLong("author_id"), ArticleType.valueOf(rs.getString("article_type")),
                ArticleStatus.valueOf(rs.getString("status")),
                rs.getObject("published_at", OffsetDateTime.class) == null
                        ? null : rs.getObject("published_at", OffsetDateTime.class).toInstant(),
                rs.getLong("version"), longSet(rs.getArray("blank_chapter_ids")), rs.getBoolean("has_revision"),
                longSet(rs.getArray("download_asset_ids"))
        )).stream().findFirst();
    }

    @Override
    @Transactional
    public long update(long articleId, long authorId, long expectedVersion, ContentArticleWriteModel model) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("actorId", authorId)
                .addValue("expectedVersion", expectedVersion).addValue("type", model.type().name())
                .addValue("status", model.status().name()).addValue("visibility", model.visibility().name())
                .addValue("title", model.title())
                .addValue("summary", model.summary()).addValue("bodyHtml", model.sanitizedBodyHtml())
                .addValue("searchText", ArticleSearchText.from(model.title(), model.summary(), model.sanitizedBodyHtml()))
                .addValue("coverAssetId", model.coverAssetId()).addValue("rating", model.rating().name())
                .addValue("publishedAt", model.publishedAt() == null ? null
                        : OffsetDateTime.ofInstant(model.publishedAt(), ZoneOffset.UTC));
        try {
            Long newVersion = jdbc.query("""
                    UPDATE content.article
                    SET status = :status, visibility = :visibility, title = :title,
                        summary = :summary, body_html = :bodyHtml, search_text = :searchText, cover_asset_id = :coverAssetId,
                        content_rating = :rating, published_at = :publishedAt,
                        updated_at = CURRENT_TIMESTAMP, version = version + 1
                    WHERE id = :articleId AND author_id = :actorId AND article_type = :type
                      AND version = :expectedVersion AND deleted_at IS NULL
                    RETURNING version
                    """, parameters, (rs, rowNumber) -> rs.getLong("version")).stream().findFirst().orElse(null);
            if (newVersion == null) throw conflict(articleId, authorId, expectedVersion);
            aggregateWriter.replace(articleId, model);
            return newVersion;
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(409, "文章排序或媒体关系与现有数据冲突");
        }
    }

    @Override
    public boolean softDelete(long articleId, long authorId, long expectedVersion) {
        return jdbc.update("""
                UPDATE content.article
                SET deleted_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :articleId AND author_id = :authorId AND version = :expectedVersion AND deleted_at IS NULL
                """, Map.of("articleId", articleId, "authorId", authorId, "expectedVersion", expectedVersion)) == 1;
    }

    @Override
    public boolean updateStatus(long articleId, long authorId, long expectedVersion, ArticleStatus status) {
        return jdbc.update("""
                UPDATE content.article
                SET status = :status, updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :articleId AND author_id = :authorId AND version = :expectedVersion AND deleted_at IS NULL
                """, Map.of("articleId", articleId, "authorId", authorId,
                "expectedVersion", expectedVersion, "status", status.name())) == 1;
    }

    private static Set<Long> longSet(Array array) throws SQLException {
        if (array == null) return Set.of();
        try {
            Set<Long> values = new HashSet<>();
            for (Object value : (Object[]) array.getArray()) values.add(((Number) value).longValue());
            return values;
        } finally {
            array.free();
        }
    }

    private BusinessException conflict(long articleId, long actorId, long expectedVersion) {
        ArticleEditState state = findState(articleId).orElse(null);
        if (state == null) return new BusinessException(404, "文章不存在");
        if (state.authorId() != actorId) return new BusinessException(403, "无权编辑他人的文章");
        if (state.version() != expectedVersion) return new BusinessException(409, "文章已被其他编辑更新，请刷新后重试");
        return new BusinessException(409, "文章编辑状态冲突");
    }
}
