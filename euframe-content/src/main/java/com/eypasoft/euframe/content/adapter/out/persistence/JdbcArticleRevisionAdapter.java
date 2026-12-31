package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.SqlTypeValue;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * 修订稿存在 content.article_revision：content 列是作者写入命令的 JSON。
 *
 * <p>JSON 的形状是持久化细节，只在这里定义：品类内容按 {@code kind}（与作品类型同名）区分，
 * 读取时忽略不认识的字段，命令以后加字段不会让已存的修订稿读不出来。</p>
 */
@Repository
public class JdbcArticleRevisionAdapter implements ArticleRevisionPort {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcArticleRevisionAdapter(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.json = revisionJson(objectMapper);
    }

    /** 在应用的 ObjectMapper（日期等格式）之上加品类区分；copy 出来改，不影响别处 */
    static ObjectMapper revisionJson(ObjectMapper objectMapper) {
        return objectMapper.copy()
                .addMixIn(CreateContentArticleCommand.TypedContentCommand.class, TypedContentJson.class)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    @Override
    public Optional<StoredRevision> find(long articleId) {
        return jdbc.query("""
                SELECT status, content, rejection_reason, submitted_at, updated_at
                FROM content.article_revision
                WHERE article_id = :articleId
                """, Map.of("articleId", articleId), this::mapRevision).stream().findFirst();
    }

    @Override
    public OptionalLong save(long articleId, long authorId, long expectedVersion, CreateContentArticleCommand content,
                             ArticleRevisionStatus status) {
        OptionalLong version = bumpVersion("""
                UPDATE content.article SET version = version + 1
                WHERE id = :articleId AND author_id = :authorId AND version = :expectedVersion
                  AND status = 'PUBLISHED' AND deleted_at IS NULL
                RETURNING version
                """, new MapSqlParameterSource().addValue("articleId", articleId).addValue("authorId", authorId)
                .addValue("expectedVersion", expectedVersion));
        if (version.isEmpty()) return version;
        // 重新提交（含审核中又改了再提交）排到队尾：审核员看到的总是最新提交的内容
        jdbc.update("""
                INSERT INTO content.article_revision (article_id, status, content, submitted_at)
                VALUES (:articleId, :status, CAST(:content AS jsonb),
                        CASE WHEN :status = 'IN_REVIEW' THEN CURRENT_TIMESTAMP END)
                ON CONFLICT (article_id) DO UPDATE
                SET status = EXCLUDED.status, content = EXCLUDED.content, rejection_reason = NULL,
                    submitted_at = EXCLUDED.submitted_at, updated_at = CURRENT_TIMESTAMP
                """, new MapSqlParameterSource().addValue("articleId", articleId).addValue("status", status.name())
                .addValue("content", write(content)));
        return version;
    }

    @Override
    public OptionalLong discard(long articleId, long authorId, long expectedVersion) {
        OptionalLong version = bumpVersion("""
                UPDATE content.article article SET version = version + 1
                WHERE article.id = :articleId AND article.author_id = :authorId AND article.version = :expectedVersion
                  AND article.deleted_at IS NULL
                  AND EXISTS (SELECT 1 FROM content.article_revision revision WHERE revision.article_id = article.id)
                RETURNING article.version
                """, new MapSqlParameterSource().addValue("articleId", articleId).addValue("authorId", authorId)
                .addValue("expectedVersion", expectedVersion));
        if (version.isPresent()) delete(articleId);
        return version;
    }

    @Override
    public OptionalLong updateInReview(long articleId, long expectedVersion, CreateContentArticleCommand content) {
        OptionalLong version = bumpVersion("""
                UPDATE content.article article SET version = version + 1
                WHERE article.id = :articleId AND article.version = :expectedVersion
                  AND article.status = 'PUBLISHED' AND article.deleted_at IS NULL
                  AND EXISTS (
                      SELECT 1 FROM content.article_revision revision
                      WHERE revision.article_id = article.id AND revision.status = 'IN_REVIEW'
                  )
                RETURNING article.version
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("expectedVersion", expectedVersion));
        if (version.isPresent()) {
            jdbc.update("""
                    UPDATE content.article_revision
                    SET content = CAST(:content AS jsonb), updated_at = CURRENT_TIMESTAMP
                    WHERE article_id = :articleId AND status = 'IN_REVIEW'
                    """, new MapSqlParameterSource()
                    .addValue("articleId", articleId)
                    .addValue("content", write(content)));
        }
        return version;
    }

    @Override
    public OptionalLong reject(long articleId, String reason, long expectedVersion) {
        OptionalLong version = bumpVersion("""
                UPDATE content.article article SET version = version + 1
                WHERE article.id = :articleId AND article.version = :expectedVersion AND article.deleted_at IS NULL
                  AND EXISTS (
                      SELECT 1 FROM content.article_revision revision
                      WHERE revision.article_id = article.id AND revision.status = 'IN_REVIEW'
                  )
                RETURNING article.version
                """, new MapSqlParameterSource().addValue("articleId", articleId).addValue("expectedVersion", expectedVersion));
        if (version.isPresent()) {
            jdbc.update("""
                    UPDATE content.article_revision
                    SET status = 'REJECTED', rejection_reason = :reason, updated_at = CURRENT_TIMESTAMP
                    WHERE article_id = :articleId
                    """, Map.of("articleId", articleId, "reason", reason));
        }
        return version;
    }

    @Override
    public void withdrawFromReview(long articleId) {
        jdbc.update("""
                UPDATE content.article_revision SET status = 'DRAFT', submitted_at = NULL, updated_at = CURRENT_TIMESTAMP
                WHERE article_id = :articleId AND status = 'IN_REVIEW'
                """, Map.of("articleId", articleId));
    }

    @Override
    public void delete(long articleId) {
        jdbc.update("DELETE FROM content.article_revision WHERE article_id = :articleId", Map.of("articleId", articleId));
    }

    @Override
    public void deleteBatch(Collection<Long> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) return;
        Long[] ids = articleIds.toArray(Long[]::new);
        SqlTypeValue idArray = (ps, paramIndex, sqlType, typeName) ->
                ps.setArray(paramIndex, ps.getConnection().createArrayOf("bigint", ids));
        jdbc.update(
                "DELETE FROM content.article_revision WHERE article_id = ANY(CAST(:ids AS bigint[]))",
                new MapSqlParameterSource().addValue("ids", idArray)
        );
    }

    private OptionalLong bumpVersion(String sql, MapSqlParameterSource parameters) {
        return jdbc.query(sql, parameters, (rs, rowNumber) -> rs.getLong(1)).stream()
                .mapToLong(Long::longValue).findFirst();
    }

    private StoredRevision mapRevision(ResultSet rs, int rowNumber) throws SQLException {
        return new StoredRevision(
                ArticleRevisionStatus.valueOf(rs.getString("status")), read(rs.getString("content")),
                rs.getString("rejection_reason"), instant(rs, "submitted_at"), instant(rs, "updated_at")
        );
    }

    private String write(CreateContentArticleCommand content) {
        try {
            return json.writeValueAsString(content);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize the article revision", exception);
        }
    }

    private CreateContentArticleCommand read(String value) {
        try {
            return json.readValue(value, CreateContentArticleCommand.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored article revision is not a readable write command", exception);
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** 每个品类都要登记在这里，漏了的品类存得进、读不出——测试按密封接口的全部实现逐一核对 */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = CreateContentArticleCommand.VideoCommand.class, name = "VIDEO"),
            @JsonSubTypes.Type(value = CreateContentArticleCommand.MusicCommand.class, name = "MUSIC"),
            @JsonSubTypes.Type(value = CreateContentArticleCommand.GalleryCommand.class, name = "GALLERY"),
            @JsonSubTypes.Type(value = CreateContentArticleCommand.GameCommand.class, name = "GAME"),
            @JsonSubTypes.Type(value = CreateContentArticleCommand.LiteratureCommand.class, name = "LITERATURE")
    })
    interface TypedContentJson { }
}
