package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.port.out.CreateContentArticlePort;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

@Repository
public class JdbcCreateContentArticleAdapter implements CreateContentArticlePort {

    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcContentArticleAggregateWriter aggregateWriter;

    public JdbcCreateContentArticleAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.aggregateWriter = new JdbcContentArticleAggregateWriter(jdbc);
    }

    @Override
    public CreateResult create(UUID requestId, long actorId, String requestSha256, ContentArticleWriteModel model) {
        int reserved = jdbc.update("""
                INSERT INTO content.article_command (request_id, actor_id, operation, request_sha256)
                VALUES (:requestId, :actorId, 'CREATE', :requestSha256)
                ON CONFLICT (request_id) DO NOTHING
                """, Map.of("requestId", requestId, "actorId", actorId, "requestSha256", requestSha256));

        if (reserved == 0) return replay(requestId, actorId, requestSha256);

        try {
            long articleId = insertArticle(actorId, model);
            jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (:articleId)", Map.of("articleId", articleId));
            aggregateWriter.writeNew(articleId, model);
            jdbc.update("""
                    UPDATE content.article_command
                    SET article_id = :articleId, completed_at = CURRENT_TIMESTAMP
                    WHERE request_id = :requestId AND actor_id = :actorId
                    """, Map.of("articleId", articleId, "requestId", requestId, "actorId", actorId));
            return new CreateResult(articleId, 0, false);
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(409, "文章 slug、排序或媒体关系与现有数据冲突");
        }
    }

    private CreateResult replay(UUID requestId, long actorId, String requestSha256) {
        CommandRow command = jdbc.query("""
                SELECT actor_id, request_sha256, article_id
                FROM content.article_command WHERE request_id = :requestId
                """, Map.of("requestId", requestId), (rs, rowNumber) -> new CommandRow(
                rs.getLong("actor_id"), rs.getString("request_sha256"), nullableLong(rs, "article_id")
        )).stream().findFirst().orElseThrow(() -> new BusinessException(409, "幂等请求状态不存在"));
        if (command.actorId() != actorId || !command.requestSha256().equals(requestSha256)) {
            throw new BusinessException(409, "Idempotency-Key 已被其他请求使用");
        }
        if (command.articleId() == null) throw new BusinessException(409, "相同请求正在处理中，请稍后重试");
        return new CreateResult(command.articleId(), 0, true);
    }

    private long insertArticle(long actorId, ContentArticleWriteModel model) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("authorId", actorId)
                .addValue("type", model.type().name())
                .addValue("status", model.status().name())
                .addValue("visibility", model.visibility().name())
                .addValue("slug", model.slug())
                .addValue("title", model.title())
                .addValue("summary", model.summary())
                .addValue("bodyHtml", model.sanitizedBodyHtml())
                .addValue("searchText", ArticleSearchText.from(model.title(), model.summary(), model.sanitizedBodyHtml()))
                .addValue("coverAssetId", model.coverAssetId())
                .addValue("rating", model.rating().name())
                .addValue("publishedAt", model.publishedAt() == null ? null : OffsetDateTime.ofInstant(model.publishedAt(), ZoneOffset.UTC));
        Long id = jdbc.queryForObject("""
                INSERT INTO content.article (
                    author_id, article_type, status, visibility, slug, title, summary, body_html, search_text,
                    cover_asset_id, content_rating, published_at
                ) VALUES (
                    :authorId, :type, :status, :visibility, :slug, :title, :summary, :bodyHtml, :searchText,
                    :coverAssetId, :rating, :publishedAt
                ) RETURNING id
                """, parameters, Long.class);
        if (id == null) throw new IllegalStateException("PostgreSQL did not return the created article ID");
        return id;
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private record CommandRow(long actorId, String requestSha256, Long articleId) { }
}
