package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase.DimensionCommand;
import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase.TermCommand;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView.Dimension;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView.SelectionMode;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView.Term;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exercises the administrative write path of {@link JdbcTaxonomyCatalogAdapter}: dimension and term
 * CRUD plus the active-only read contract that the "deactivate, never delete" policy depends on.
 *
 * <p>The sibling {@code JdbcTaxonomyCatalogIntegrationTest} covers the database guard triggers on
 * {@code article_taxonomy}; this class covers the catalog port the admin console drives. All rows
 * use the {@code it-} key prefix so cleanup never touches seeded or sibling-test data.</p>
 */
class JdbcTaxonomyCatalogAdapterIntegrationTest {
    private JdbcTemplate jdbc;
    private TaxonomyCatalogPort adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcTaxonomyCatalogAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void createsDimensionWithTermsAndReadsThemBackInPositionOrder() {
        Dimension dimension = adapter.insertDimension(ArticleType.VIDEO,
                new DimensionCommand("it-format", "视频形式", "Format", "desc", SelectionMode.MULTI, true, 10));
        assertThat(dimension.id()).isPositive();
        assertThat(dimension.articleType()).isEqualTo(ArticleType.VIDEO);
        assertThat(dimension.key()).isEqualTo("it-format");
        assertThat(dimension.description()).isEqualTo("desc");
        assertThat(dimension.selectionMode()).isEqualTo(SelectionMode.MULTI);
        assertThat(dimension.terms()).isEmpty();

        adapter.insertTerm(dimension.id(), new TermCommand("it-a", "甲", "A", null, null, true, 20));
        adapter.insertTerm(dimension.id(), new TermCommand("it-b", "乙", "B", "d", null, true, 10));

        Dimension found = readDimension(ArticleType.VIDEO, dimension.id(), false);
        // Ordered by (position, id): it-b(10) before it-a(20).
        assertThat(found.terms()).extracting(Term::key).containsExactly("it-b", "it-a");
    }

    @Test
    void activeOnlyReadHidesDeactivatedTerms() {
        Dimension dimension = adapter.insertDimension(ArticleType.VIDEO,
                new DimensionCommand("it-genre", "题材", "Genre", null, SelectionMode.MULTI, true, 10));
        adapter.insertTerm(dimension.id(), new TermCommand("it-live", "真人", "Live", null, null, true, 10));
        adapter.insertTerm(dimension.id(), new TermCommand("it-old", "停用", "Old", null, null, false, 20));

        assertThat(readDimension(ArticleType.VIDEO, dimension.id(), true).terms())
                .extracting(Term::key).containsExactly("it-live");
        assertThat(readDimension(ArticleType.VIDEO, dimension.id(), false).terms())
                .extracting(Term::key).containsExactlyInAnyOrder("it-live", "it-old");
    }

    @Test
    void deactivatedDimensionVanishesFromActiveOnlyButRowRemains() {
        Dimension dimension = adapter.insertDimension(ArticleType.MUSIC,
                new DimensionCommand("it-mood", "情绪", "Mood", null, SelectionMode.MULTI, false, 10));

        assertThat(adapter.findCatalog(ArticleType.MUSIC, true).dimensions())
                .noneMatch(candidate -> candidate.id() == dimension.id());
        assertThat(adapter.findCatalog(ArticleType.MUSIC, false).dimensions())
                .anyMatch(candidate -> candidate.id() == dimension.id());
    }

    @Test
    void updatesDimensionFields() {
        Dimension dimension = adapter.insertDimension(ArticleType.VIDEO,
                new DimensionCommand("it-format", "形式", "Format", null, SelectionMode.MULTI, true, 10));

        Dimension updated = adapter.updateDimension(dimension.id(),
                new DimensionCommand("it-format", "形式二", "Format2", "new", SelectionMode.SINGLE, false, 30));

        assertThat(updated.id()).isEqualTo(dimension.id());
        assertThat(updated.nameZh()).isEqualTo("形式二");
        assertThat(updated.nameEn()).isEqualTo("Format2");
        assertThat(updated.description()).isEqualTo("new");
        assertThat(updated.selectionMode()).isEqualTo(SelectionMode.SINGLE);
        assertThat(updated.active()).isFalse();
        assertThat(updated.position()).isEqualTo(30);
    }

    @Test
    void updatesTermIncludingParentAssignment() {
        Dimension dimension = adapter.insertDimension(ArticleType.VIDEO,
                new DimensionCommand("it-format", "形式", "Format", null, SelectionMode.MULTI, true, 10));
        Term parent = adapter.insertTerm(dimension.id(), new TermCommand("it-root", "根", "Root", null, null, true, 10));
        Term child = adapter.insertTerm(dimension.id(), new TermCommand("it-child", "子", "Child", null, null, true, 20));

        Term updated = adapter.updateTerm(child.id(),
                new TermCommand("it-child", "子二", "Child2", "d", parent.id(), false, 25));

        assertThat(updated.id()).isEqualTo(child.id());
        assertThat(updated.parentId()).isEqualTo(parent.id());
        assertThat(updated.nameZh()).isEqualTo("子二");
        assertThat(updated.active()).isFalse();
        assertThat(updated.position()).isEqualTo(25);
    }

    @Test
    void rejectsDuplicateDimensionKeyWithConflict() {
        adapter.insertDimension(ArticleType.VIDEO,
                new DimensionCommand("it-dup", "甲", "A", null, SelectionMode.MULTI, true, 10));

        assertThatThrownBy(() -> adapter.insertDimension(ArticleType.VIDEO,
                new DimensionCommand("it-dup", "乙", "B", null, SelectionMode.MULTI, true, 20)))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getStatus()).isEqualTo(409));
    }

    @Test
    void rejectsDuplicateTermKeyWithinDimensionWithConflict() {
        Dimension dimension = adapter.insertDimension(ArticleType.VIDEO,
                new DimensionCommand("it-format", "形式", "Format", null, SelectionMode.MULTI, true, 10));
        adapter.insertTerm(dimension.id(), new TermCommand("it-x", "甲", "A", null, null, true, 10));

        assertThatThrownBy(() -> adapter.insertTerm(dimension.id(),
                new TermCommand("it-x", "乙", "B", null, null, true, 20)))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getStatus()).isEqualTo(409));
    }

    @Test
    void rejectsUnknownDimensionUpdateWithNotFound() {
        assertThatThrownBy(() -> adapter.updateDimension(999_999_999L,
                new DimensionCommand("it-x", "甲", "A", null, SelectionMode.MULTI, true, 0)))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getStatus()).isEqualTo(404));
    }

    @Test
    void rejectsUnknownTermUpdateWithNotFound() {
        assertThatThrownBy(() -> adapter.updateTerm(999_999_999L,
                new TermCommand("it-x", "甲", "A", null, null, true, 0)))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getStatus()).isEqualTo(404));
    }

    @Test
    void filtersCatalogByArticleType() {
        adapter.insertDimension(ArticleType.VIDEO,
                new DimensionCommand("it-vformat", "视频", "Video", null, SelectionMode.MULTI, true, 10));
        adapter.insertDimension(ArticleType.MUSIC,
                new DimensionCommand("it-mgenre", "音乐", "Music", null, SelectionMode.MULTI, true, 10));

        var video = adapter.findCatalog(ArticleType.VIDEO, false);
        assertThat(video.dimensions()).allMatch(dimension -> dimension.articleType() == ArticleType.VIDEO);
        assertThat(video.dimensions()).anyMatch(dimension -> "it-vformat".equals(dimension.key()));
        assertThat(video.dimensions()).noneMatch(dimension -> "it-mgenre".equals(dimension.key()));
    }

    private Dimension readDimension(ArticleType type, long dimensionId, boolean activeOnly) {
        return adapter.findCatalog(type, activeOnly).dimensions().stream()
                .filter(candidate -> candidate.id() == dimensionId)
                .findFirst()
                .orElseThrow(() -> new AssertionError("dimension " + dimensionId + " not present in catalog"));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("""
                UPDATE content.taxonomy_term SET parent_id = NULL
                WHERE dimension_id IN (SELECT id FROM content.taxonomy_dimension WHERE dimension_key LIKE 'it-%')
                """);
        jdbc.update("""
                DELETE FROM content.taxonomy_term
                WHERE dimension_id IN (SELECT id FROM content.taxonomy_dimension WHERE dimension_key LIKE 'it-%')
                """);
        jdbc.update("DELETE FROM content.taxonomy_dimension WHERE dimension_key LIKE 'it-%'");
    }
}
