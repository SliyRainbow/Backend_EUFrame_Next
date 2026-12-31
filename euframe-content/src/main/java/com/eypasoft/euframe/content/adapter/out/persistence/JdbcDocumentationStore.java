package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.content.application.port.out.DocumentationStore;
import com.eypasoft.euframe.content.api.query.DocumentationView;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Bounded documentation queries and transactional writes with optimistic concurrency. */
@Repository
public class JdbcDocumentationStore implements DocumentationStore {
    private static final String COLUMNS = "d.id,d.category_id,c.title category_title,d.slug,d.title,d.summary,d.status,d.position,d.version,d.updated_at";
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcDocumentationStore(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public List<DocumentationView.Category> categories() {
        return jdbc.query("SELECT id,slug,title,description,position,version FROM content.document_category ORDER BY position,id LIMIT 100",
                Map.of(), (rs, n) -> category(rs));
    }

    @Override
    public PageResult<DocumentationView.Summary> list(boolean publishedOnly, String keyword, Long categoryId, PageWindow page) {
        String filter = " WHERE true" + (publishedOnly ? " AND d.status='PUBLISHED'" : "")
                + (categoryId == null ? "" : " AND d.category_id=:category")
                + (keyword.isBlank() ? "" : " AND d.search_text ILIKE :keyword ESCAPE '\\'");
        var params = new MapSqlParameterSource().addValue("category", categoryId)
                .addValue("keyword", "%" + SqlLikePatterns.escape(keyword) + "%")
                .addValue("limit", page.size()).addValue("offset", page.offset());
        long count = jdbc.queryForObject("SELECT count(*) FROM content.document d" + filter, params, Long.class);
        var items = jdbc.query("SELECT " + COLUMNS + " FROM content.document d JOIN content.document_category c ON c.id=d.category_id"
                + filter + " ORDER BY c.position,c.id,d.position,d.id LIMIT :limit OFFSET :offset", params,
                (rs, n) -> new DocumentationView.Summary(rs.getString("id"), rs.getString("category_id"), rs.getString("category_title"),
                        rs.getString("slug"), rs.getString("title"), rs.getString("summary"), DocumentationView.Status.valueOf(rs.getString("status")),
                        rs.getInt("position"), rs.getLong("version"), instant(rs, "updated_at")));
        return PageResult.of(items, page, count);
    }

    @Override
    public Optional<DocumentationView.Detail> find(long id) { return detail("d.id=:value", id); }

    @Override
    public Optional<DocumentationView.Detail> published(String slug) { return detail("d.slug=:value AND d.status='PUBLISHED'", slug); }

    private Optional<DocumentationView.Detail> detail(String filter, Object value) {
        return jdbc.query("SELECT " + COLUMNS + ",d.body_html,d.published_at FROM content.document d"
                        + " JOIN content.document_category c ON c.id=d.category_id WHERE " + filter,
                Map.of("value", value), (rs, n) -> new DocumentationView.Detail(rs.getString("id"), rs.getString("category_id"), rs.getString("category_title"),
                        rs.getString("slug"), rs.getString("title"), rs.getString("summary"), rs.getString("body_html"),
                        DocumentationView.Status.valueOf(rs.getString("status")), rs.getInt("position"), rs.getLong("version"),
                        instant(rs, "updated_at"), instant(rs, "published_at"))).stream().findFirst();
    }

    @Override
    public Optional<String> resolveRoute(String path) {
        return jdbc.query("SELECT d.slug FROM content.document_route r JOIN content.document d ON d.id=r.document_id"
                        + " WHERE r.path=:path AND d.status='PUBLISHED'",
                Map.of("path", path), (rs, n) -> "/docs/" + rs.getString(1)).stream().findFirst();
    }

    @Override
    public long save(Long id, DocumentationView.Write write, String publicText, List<Long> imageIds, long operatorId) {
        if (jdbc.queryForList("SELECT id FROM content.document_category WHERE id=:id FOR KEY SHARE", Map.of("id", write.categoryId()), Long.class).isEmpty()) {
            throw new BusinessException(400, "请选择有效的文档分类");
        }
        var params = new MapSqlParameterSource().addValue("id", id).addValue("category", write.categoryId())
                .addValue("slug", write.slug()).addValue("title", write.title()).addValue("summary", write.summary())
                .addValue("body", write.bodyHtml()).addValue("search", publicText).addValue("status", write.status().name())
                .addValue("position", write.position()).addValue("version", write.version()).addValue("operator", operatorId);
        long savedId;
        if (id == null) {
            List<Long> inserted = jdbc.queryForList("""
                    INSERT INTO content.document(category_id,slug,title,summary,body_html,search_text,status,position,created_by,updated_by,published_at)
                    VALUES (:category,:slug,:title,:summary,:body,:search,:status,:position,:operator,:operator,
                        CASE WHEN :status='PUBLISHED' THEN CURRENT_TIMESTAMP END)
                    ON CONFLICT(slug) DO NOTHING RETURNING id
                    """, params, Long.class);
            if (inserted.isEmpty()) throw new BusinessException(409, "文档地址已被使用");
            savedId = inserted.getFirst();
        } else {
            int updated = jdbc.update("""
                    UPDATE content.document SET category_id=:category,title=:title,summary=:summary,body_html=:body,
                        search_text=:search,status=:status,position=:position,version=version+1,updated_by=:operator,updated_at=CURRENT_TIMESTAMP,
                        published_at=CASE WHEN :status='PUBLISHED' THEN coalesce(published_at,CURRENT_TIMESTAMP) ELSE published_at END
                    WHERE id=:id AND version=:version AND slug=:slug
                    """, params);
            if (updated != 1) throw new BusinessException(409, "文档已变更，请重新加载；已有文档的地址不可修改");
            savedId = id;
        }
        // Share-lock referenced assets before changing associations; deletion takes an exclusive lock.
        if (!imageIds.isEmpty()) {
            var valid = jdbc.queryForList("""
                    SELECT a.id FROM content.media_asset a WHERE a.id IN (:assets) AND a.status='READY' AND a.media_kind='IMAGE'
                      AND (a.owner_id=:operator OR EXISTS (SELECT 1 FROM content.document_image i WHERE i.document_id=:document AND i.asset_id=a.id))
                    ORDER BY a.id FOR SHARE OF a
                    """, Map.of("assets", imageIds, "operator", operatorId, "document", savedId), Long.class);
            if (valid.size() != imageIds.size()) throw new BusinessException(400, "文档图片不可用或不属于当前账号");
        }
        jdbc.update("DELETE FROM content.document_image WHERE document_id=:id", Map.of("id", savedId));
        var references = imageIds.stream().map(asset -> new MapSqlParameterSource("document", savedId).addValue("asset", asset))
                .toArray(MapSqlParameterSource[]::new);
        if (references.length > 0) jdbc.batchUpdate("INSERT INTO content.document_image(document_id,asset_id) VALUES (:document,:asset)", references);
        return savedId;
    }

    @Override
    public void delete(long id, long version) {
        if (jdbc.update("DELETE FROM content.document WHERE id=:id AND version=:version AND status<>'PUBLISHED'", Map.of("id", id, "version", version)) != 1) {
            throw new BusinessException(409, "请先下线文档，或重新加载最新版本");
        }
    }

    @Override
    public DocumentationView.Category saveCategory(Long id, DocumentationView.CategoryWrite write) {
        var params = new MapSqlParameterSource().addValue("id", id).addValue("slug", write.slug()).addValue("title", write.title())
                .addValue("description", write.description()).addValue("position", write.position()).addValue("version", write.version());
        List<Long> ids;
        if (id == null) {
            jdbc.getJdbcTemplate().execute("SELECT pg_advisory_xact_lock(hashtextextended('content:document-categories',0))");
            if (jdbc.queryForObject("SELECT count(*) FROM content.document_category", Map.of(), Integer.class) >= 100) {
                throw new BusinessException(400, "最多可创建100个文档分类");
            }
            ids = jdbc.queryForList("""
                    INSERT INTO content.document_category(slug,title,description,position)
                    VALUES (:slug,:title,:description,:position) ON CONFLICT(slug) DO NOTHING RETURNING id
                    """, params, Long.class);
        } else {
            ids = jdbc.queryForList("""
                    UPDATE content.document_category SET title=:title,description=:description,position=:position,
                        version=version+1,updated_at=CURRENT_TIMESTAMP
                    WHERE id=:id AND version=:version AND slug=:slug RETURNING id
                    """, params, Long.class);
        }
        if (ids.isEmpty()) throw new BusinessException(409, "分类已变更或地址已被使用");
        return jdbc.queryForObject("SELECT id,slug,title,description,position,version FROM content.document_category WHERE id=:id",
                Map.of("id", ids.getFirst()), (rs, n) -> category(rs));
    }

    @Override
    public void deleteCategory(long id, long version) {
        jdbc.queryForList("SELECT id FROM content.document_category WHERE id=:id FOR UPDATE", Map.of("id", id), Long.class);
        if (jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM content.document WHERE category_id=:id)", Map.of("id", id), Boolean.class)) {
            throw new BusinessException(409, "请先移走分类内的文档");
        }
        if (jdbc.update("DELETE FROM content.document_category WHERE id=:id AND version=:version", Map.of("id", id, "version", version)) != 1) {
            throw new BusinessException(409, "分类已变更，请重新加载");
        }
    }

    private static DocumentationView.Category category(ResultSet rs) throws SQLException {
        return new DocumentationView.Category(rs.getString("id"), rs.getString("slug"), rs.getString("title"),
                rs.getString("description"), rs.getInt("position"), rs.getLong("version"));
    }
    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
