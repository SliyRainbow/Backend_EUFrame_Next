package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase.DimensionCommand;
import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase.TermCommand;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcTaxonomyCatalogAdapter implements TaxonomyCatalogPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcTaxonomyCatalogAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ContentTaxonomyView.Catalog findCatalog(ArticleType articleType, boolean activeOnly) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("articleType", articleType == null ? null : articleType.name())
                .addValue("activeOnly", activeOnly);
        // :articleType is nullable (null = every domain). Spring binds an untyped NULL, so the
        // parameter needs an explicit CAST or PostgreSQL rejects the plan with
        // "could not determine data type of parameter $1". This path is reached by the "all domains"
        // read and by every insert/update (findDimension re-reads through findCatalog(null, ...)).
        List<DimensionRow> dimensions = jdbc.query("""
                SELECT id, article_type, dimension_key, name_zh, name_en, description,
                       selection_mode, active, position
                FROM content.taxonomy_dimension
                WHERE (CAST(:articleType AS varchar) IS NULL OR article_type = CAST(:articleType AS varchar))
                  AND (:activeOnly = FALSE OR active)
                ORDER BY article_type, position, id
                """, parameters, this::dimensionRow);
        if (dimensions.isEmpty()) return new ContentTaxonomyView.Catalog(List.of());

        List<Long> dimensionIds = dimensions.stream().map(DimensionRow::id).toList();
        List<TermRow> terms = jdbc.query("""
                SELECT id, dimension_id, term_key, name_zh, name_en, description,
                       parent_id, active, position
                FROM content.taxonomy_term
                WHERE dimension_id IN (:dimensionIds)
                  AND (:activeOnly = FALSE OR active)
                ORDER BY dimension_id, position, id
                """, new MapSqlParameterSource()
                .addValue("dimensionIds", dimensionIds).addValue("activeOnly", activeOnly), this::termRow);

        Map<Long, List<ContentTaxonomyView.Term>> grouped = new java.util.LinkedHashMap<>();
        terms.forEach(term -> grouped.computeIfAbsent(term.dimensionId(), ignored -> new ArrayList<>())
                .add(term.view()));
        return new ContentTaxonomyView.Catalog(dimensions.stream().map(dimension -> new ContentTaxonomyView.Dimension(
                dimension.id(), dimension.articleType(), dimension.key(), dimension.nameZh(), dimension.nameEn(),
                dimension.description(), dimension.selectionMode(), dimension.active(), dimension.position(),
                grouped.getOrDefault(dimension.id(), List.of())
        )).toList());
    }

    @Override
    public ContentTaxonomyView.Dimension insertDimension(ArticleType articleType, DimensionCommand command) {
        try {
            Long id = jdbc.queryForObject("""
                    INSERT INTO content.taxonomy_dimension
                        (article_type, dimension_key, name_zh, name_en, description, selection_mode, active, position)
                    VALUES (:articleType, :key, :nameZh, :nameEn, :description, :selectionMode, :active, :position)
                    RETURNING id
                    """, dimensionParameters(articleType, command), Long.class);
            return findDimension(id, false);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("分类维度已经存在或不符合目录约束", exception);
        }
    }

    @Override
    public ContentTaxonomyView.Dimension updateDimension(long dimensionId, DimensionCommand command) {
        try {
            Long id = jdbc.query("""
                    UPDATE content.taxonomy_dimension
                    SET dimension_key = :key, name_zh = :nameZh, name_en = :nameEn,
                        description = :description, selection_mode = :selectionMode,
                        active = :active, position = :position
                    WHERE id = :id
                    RETURNING id
                    """, dimensionParameters(null, command).addValue("id", dimensionId),
                    (rs, rowNumber) -> rs.getLong("id")).stream().findFirst().orElse(null);
            if (id == null) throw new BusinessException(404, "分类维度不存在");
            return findDimension(id, false);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("分类维度无法更新，可能与已有文章分类不兼容", exception);
        }
    }

    @Override
    public ContentTaxonomyView.Term insertTerm(long dimensionId, TermCommand command) {
        try {
            Long id = jdbc.queryForObject("""
                    INSERT INTO content.taxonomy_term
                        (dimension_id, term_key, name_zh, name_en, description, parent_id, active, position)
                    VALUES (:dimensionId, :key, :nameZh, :nameEn, :description, :parentId, :active, :position)
                    RETURNING id
                    """, termParameters(dimensionId, command), Long.class);
            return findTerm(id);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("分类项已经存在或不符合目录约束", exception);
        }
    }

    @Override
    public ContentTaxonomyView.Term updateTerm(long termId, TermCommand command) {
        try {
            Long id = jdbc.query("""
                    UPDATE content.taxonomy_term
                    SET term_key = :key, name_zh = :nameZh, name_en = :nameEn,
                        description = :description, parent_id = :parentId,
                        active = :active, position = :position
                    WHERE id = :id
                    RETURNING id
                    """, termParameters(0, command).addValue("id", termId),
                    (rs, rowNumber) -> rs.getLong("id")).stream().findFirst().orElse(null);
            if (id == null) throw new BusinessException(404, "分类项不存在");
            return findTerm(id);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("分类项无法更新，可能与已有文章分类不兼容", exception);
        }
    }

    private ContentTaxonomyView.Dimension findDimension(long id, boolean activeOnly) {
        ContentTaxonomyView.Catalog catalog = findCatalog(null, activeOnly);
        return catalog.dimensions().stream().filter(item -> item.id() == id).findFirst()
                .orElseThrow(() -> new BusinessException(404, "分类维度不存在"));
    }

    private ContentTaxonomyView.Term findTerm(long id) {
        return jdbc.query("""
                SELECT id, dimension_id, term_key, name_zh, name_en, description, parent_id, active, position
                FROM content.taxonomy_term WHERE id = :id
                """, Map.of("id", id), this::termRow).stream().findFirst()
                .map(TermRow::view).orElseThrow(() -> new BusinessException(404, "分类项不存在"));
    }

    private MapSqlParameterSource dimensionParameters(ArticleType articleType, DimensionCommand command) {
        return new MapSqlParameterSource()
                .addValue("articleType", articleType == null ? null : articleType.name())
                .addValue("key", command.key()).addValue("nameZh", command.nameZh())
                .addValue("nameEn", command.nameEn()).addValue("description", command.description())
                .addValue("selectionMode", command.selectionMode().name()).addValue("active", command.active())
                .addValue("position", command.position());
    }

    private MapSqlParameterSource termParameters(long dimensionId, TermCommand command) {
        return new MapSqlParameterSource()
                .addValue("dimensionId", dimensionId == 0 ? null : dimensionId)
                .addValue("key", command.key()).addValue("nameZh", command.nameZh())
                .addValue("nameEn", command.nameEn()).addValue("description", command.description())
                .addValue("parentId", command.parentId()).addValue("active", command.active())
                .addValue("position", command.position());
    }

    private DimensionRow dimensionRow(ResultSet rs, int rowNumber) throws SQLException {
        return new DimensionRow(rs.getLong("id"), ArticleType.valueOf(rs.getString("article_type")),
                rs.getString("dimension_key"), rs.getString("name_zh"), rs.getString("name_en"),
                rs.getString("description"), ContentTaxonomyView.SelectionMode.valueOf(rs.getString("selection_mode")),
                rs.getBoolean("active"), rs.getInt("position"));
    }

    private TermRow termRow(ResultSet rs, int rowNumber) throws SQLException {
        long id = rs.getLong("id");
        Long parentId = rs.getObject("parent_id", Long.class);
        return new TermRow(id, rs.getLong("dimension_id"), rs.getString("term_key"), rs.getString("name_zh"),
                rs.getString("name_en"), rs.getString("description"), parentId, rs.getBoolean("active"),
                rs.getInt("position"));
    }

    private static BusinessException conflict(String message, DataIntegrityViolationException exception) {
        return new BusinessException(409, message);
    }

    private record DimensionRow(long id, ArticleType articleType, String key, String nameZh, String nameEn,
                                String description, ContentTaxonomyView.SelectionMode selectionMode,
                                boolean active, int position) { }

    private record TermRow(long id, long dimensionId, String key, String nameZh, String nameEn, String description,
                           Long parentId, boolean active, int position) {
        ContentTaxonomyView.Term view() {
            return new ContentTaxonomyView.Term(id, dimensionId, key, nameZh, nameEn, description,
                    parentId, active, position);
        }
    }
}
