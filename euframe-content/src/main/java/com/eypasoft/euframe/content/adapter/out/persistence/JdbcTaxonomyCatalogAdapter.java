package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase.TermCommand;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcTaxonomyCatalogAdapter implements TaxonomyCatalogPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcTaxonomyCatalogAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Cacheable(
            cacheNames = "content-taxonomy",
            key = "(#articleType == null ? 'ALL' : #articleType.name()) + ':' + #activeOnly",
            sync = true)
    public ContentTaxonomyView.Catalog findCatalog(ArticleType articleType, boolean activeOnly) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("articleType", articleType == null ? null : articleType.name())
                .addValue("activeOnly", activeOnly);
        // activeOnly = true 时同时过滤掉父分类已停用的子项，确保前台与投稿器不会读到悬空子分类。
        List<ContentTaxonomyView.Term> terms = jdbc.query("""
                SELECT tm.id, tm.article_type, tm.term_key, tm.name_zh, tm.name_en, tm.description,
                       tm.icon, tm.parent_id, tm.active, tm.position
                FROM content.taxonomy_term tm
                LEFT JOIN content.taxonomy_term parent ON parent.id = tm.parent_id
                WHERE (CAST(:articleType AS varchar) IS NULL OR tm.article_type = CAST(:articleType AS varchar))
                  AND (:activeOnly = FALSE OR (tm.active AND (parent.id IS NULL OR parent.active)))
                ORDER BY tm.article_type, tm.position, tm.id
                """, parameters, this::termRow);
        return new ContentTaxonomyView.Catalog(terms);
    }

    @Override
    public Optional<ContentTaxonomyView.Term> findTerm(long termId) {
        return jdbc.query("""
                SELECT id, article_type, term_key, name_zh, name_en, description, icon, parent_id, active, position
                FROM content.taxonomy_term
                WHERE id = :id
                """, Map.of("id", termId), this::termRow).stream().findFirst();
    }

    @Override
    @CacheEvict(cacheNames = "content-taxonomy", allEntries = true)
    public ContentTaxonomyView.Term insertTerm(ArticleType articleType, TermCommand command) {
        try {
            Long id = jdbc.queryForObject("""
                    INSERT INTO content.taxonomy_term
                        (article_type, term_key, name_zh, name_en, description, icon, parent_id, active, position)
                    VALUES (:articleType, :key, :nameZh, :nameEn, :description, :icon, :parentId, :active, :position)
                    RETURNING id
                    """, termParameters(articleType, command), Long.class);
            return findTerm(id).orElseThrow(() -> new BusinessException(404, "分类不存在"));
        } catch (DataIntegrityViolationException exception) {
            throw conflict("分类标识已存在或不符合层级约束", exception);
        }
    }

    @Override
    @CacheEvict(cacheNames = "content-taxonomy", allEntries = true)
    public ContentTaxonomyView.Term updateTerm(long termId, TermCommand command) {
        try {
            Long id = jdbc.query("""
                    UPDATE content.taxonomy_term
                    SET term_key = :key, name_zh = :nameZh, name_en = :nameEn,
                        description = :description, icon = :icon, parent_id = :parentId,
                        active = :active, position = :position
                    WHERE id = :id
                    RETURNING id
                    """, termParameters(null, command).addValue("id", termId),
                    (rs, rowNumber) -> rs.getLong("id")).stream().findFirst().orElse(null);
            if (id == null) throw new BusinessException(404, "分类不存在");
            return findTerm(id).orElseThrow(() -> new BusinessException(404, "分类不存在"));
        } catch (DataIntegrityViolationException exception) {
            throw conflict("分类无法更新，标识冲突或不符合层级约束", exception);
        }
    }

    @Override
    @CacheEvict(cacheNames = "content-taxonomy", allEntries = true)
    public void deleteTerm(long termId) {
        try {
            int affected = jdbc.update("DELETE FROM content.taxonomy_term WHERE id = :id", Map.of("id", termId));
            if (affected == 0) throw new BusinessException(404, "分类不存在");
        } catch (DataIntegrityViolationException exception) {
            throw conflict("该分类下仍有子分类或已被作品引用，请先迁移或改为停用", exception);
        }
    }

    @Override
    public boolean hasActiveChildren(long parentTermId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM content.taxonomy_term WHERE parent_id = :id AND active)",
                Map.of("id", parentTermId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean hasAnyChildren(long parentTermId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM content.taxonomy_term WHERE parent_id = :id)",
                Map.of("id", parentTermId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean isReferencedByArticles(long termId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM content.article_taxonomy WHERE term_id = :id)",
                Map.of("id", termId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    private MapSqlParameterSource termParameters(ArticleType articleType, TermCommand command) {
        return new MapSqlParameterSource()
                .addValue("articleType", articleType == null ? null : articleType.name())
                .addValue("key", command.key())
                .addValue("nameZh", command.nameZh())
                .addValue("nameEn", command.nameEn())
                .addValue("description", command.description())
                .addValue("icon", command.icon())
                .addValue("parentId", command.parentId())
                .addValue("active", command.active())
                .addValue("position", command.position());
    }

    private ContentTaxonomyView.Term termRow(ResultSet rs, int rowNumber) throws SQLException {
        return new ContentTaxonomyView.Term(
                rs.getLong("id"),
                ArticleType.valueOf(rs.getString("article_type")),
                rs.getString("term_key"),
                rs.getString("name_zh"),
                rs.getString("name_en"),
                rs.getString("description"),
                rs.getString("icon"),
                rs.getObject("parent_id", Long.class),
                rs.getBoolean("active"),
                rs.getInt("position")
        );
    }

    private static BusinessException conflict(String message, DataIntegrityViolationException exception) {
        return new BusinessException(409, message);
    }
}
