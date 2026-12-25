package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase.TermCommand;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView.Term;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exercises {@link JdbcTaxonomyCatalogAdapter} against the simplified {@link ArticleType}-scoped
 * two-level work category tree ({@code content.taxonomy_term}).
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
    void createsTermsUnderArticleTypeAndReadsThemBackInPositionOrder() {
        adapter.insertTerm(ArticleType.VIDEO, new TermCommand("it-a", "甲", "A", null, null, true, 20));
        adapter.insertTerm(ArticleType.VIDEO, new TermCommand("it-b", "乙", "B", "d", null, true, 10));

        var terms = adapter.findCatalog(ArticleType.VIDEO, false).terms().stream()
                .filter(term -> term.key().startsWith("it-"))
                .toList();
        assertThat(terms).extracting(Term::key).containsExactly("it-b", "it-a");
    }

    @Test
    void activeOnlyReadHidesDeactivatedTermsAndChildrenOfDeactivatedParents() {
        Term parent = adapter.insertTerm(ArticleType.VIDEO,
                new TermCommand("it-parent", "父级", "Parent", null, null, false, 10));
        adapter.insertTerm(ArticleType.VIDEO,
                new TermCommand("it-child-under-inactive", "子项", "Child", null, parent.id(), true, 15));
        adapter.insertTerm(ArticleType.VIDEO,
                new TermCommand("it-live", "真人", "Live", null, null, true, 20));
        adapter.insertTerm(ArticleType.VIDEO,
                new TermCommand("it-old", "停用", "Old", null, null, false, 30));

        assertThat(adapter.findCatalog(ArticleType.VIDEO, true).terms())
                .filteredOn(term -> term.key().startsWith("it-"))
                .extracting(Term::key)
                .containsExactly("it-live");
        assertThat(adapter.findCatalog(ArticleType.VIDEO, false).terms())
                .filteredOn(term -> term.key().startsWith("it-"))
                .extracting(Term::key)
                .containsExactlyInAnyOrder("it-parent", "it-child-under-inactive", "it-live", "it-old");
    }

    @Test
    void updatesAndDeletesUnusedTerm() {
        Term root = adapter.insertTerm(ArticleType.VIDEO,
                new TermCommand("it-root", "根", "Root", null, null, true, 10));
        Term child = adapter.insertTerm(ArticleType.VIDEO,
                new TermCommand("it-child", "子", "Child", null, null, true, 20));

        Term updated = adapter.updateTerm(child.id(),
                new TermCommand("it-child", "子二", "Child2", "d", "i-lucide-film", root.id(), false, 25));

        assertThat(updated.id()).isEqualTo(child.id());
        assertThat(updated.parentId()).isEqualTo(root.id());
        assertThat(updated.nameZh()).isEqualTo("子二");
        assertThat(updated.icon()).isEqualTo("i-lucide-film");
        assertThat(updated.active()).isFalse();
        assertThat(updated.position()).isEqualTo(25);
        assertThat(adapter.hasAnyChildren(root.id())).isTrue();

        adapter.deleteTerm(child.id());
        assertThat(adapter.findTerm(child.id())).isEmpty();
        assertThat(adapter.hasAnyChildren(root.id())).isFalse();
    }

    @Test
    void rejectsDuplicateTermKeyWithinSameArticleTypeWithConflict() {
        adapter.insertTerm(ArticleType.VIDEO, new TermCommand("it-x", "甲", "A", null, null, true, 10));

        assertThatThrownBy(() -> adapter.insertTerm(ArticleType.VIDEO,
                new TermCommand("it-x", "乙", "B", null, null, true, 20)))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getStatus()).isEqualTo(409));
    }

    @Test
    void rejectsUnknownTermUpdateAndDeleteWithNotFound() {
        assertThatThrownBy(() -> adapter.updateTerm(999_999_999L,
                new TermCommand("it-x", "甲", "A", null, null, true, 0)))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getStatus()).isEqualTo(404));

        assertThatThrownBy(() -> adapter.deleteTerm(999_999_999L))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getStatus()).isEqualTo(404));
    }

    @Test
    void filtersCatalogByArticleTypeAndSupportsFullCatalogRead() {
        adapter.insertTerm(ArticleType.VIDEO, new TermCommand("it-vterm", "视频", "Video", null, null, true, 10));
        adapter.insertTerm(ArticleType.MUSIC, new TermCommand("it-mterm", "音乐", "Music", null, null, true, 10));

        var video = adapter.findCatalog(ArticleType.VIDEO, false);
        assertThat(video.terms()).allMatch(term -> term.articleType() == ArticleType.VIDEO);
        assertThat(video.terms()).anyMatch(term -> "it-vterm".equals(term.key()));
        assertThat(video.terms()).noneMatch(term -> "it-mterm".equals(term.key()));

        var all = adapter.findCatalog(null, false);
        assertThat(all.terms()).extracting(Term::key).contains("it-vterm", "it-mterm");
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("UPDATE content.taxonomy_term SET parent_id = NULL WHERE term_key LIKE 'it-%'");
        jdbc.update("DELETE FROM content.taxonomy_term WHERE term_key LIKE 'it-%'");
    }
}
