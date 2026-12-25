package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Resolves submitted taxonomy term IDs into validated {@link ContentArticleWriteModel.TaxonomyAssignment} entries
 * shared by creator authoring and moderator revision flows.
 */
final class TaxonomyAssignmentResolver {

    static final int MAX_TERMS = 64;

    private TaxonomyAssignmentResolver() {
    }

    static List<ContentArticleWriteModel.TaxonomyAssignment> resolve(
            TaxonomyCatalogPort taxonomyCatalog, ArticleType type, List<Long> termIds
    ) {
        if (termIds == null || termIds.isEmpty()) return List.of();
        List<Long> distinct = termIds.stream().filter(Objects::nonNull).filter(id -> id > 0).distinct().toList();
        if (distinct.isEmpty()) return List.of();
        if (distinct.size() > MAX_TERMS) throw new BusinessException("子分类数量超出允许范围");
        if (taxonomyCatalog == null) throw new BusinessException("所选子分类不属于该分区或已停用");

        ContentTaxonomyView.Catalog catalog = taxonomyCatalog.findCatalog(type, true);
        Set<Long> validIds = new HashSet<>();
        for (ContentTaxonomyView.Term term : catalog.terms()) {
            validIds.add(term.id());
        }

        List<ContentArticleWriteModel.TaxonomyAssignment> assignments = new ArrayList<>(distinct.size());
        int position = 0;
        for (Long termId : distinct) {
            if (!validIds.contains(termId)) {
                throw new BusinessException("所选子分类不属于该分区或已停用");
            }
            assignments.add(new ContentArticleWriteModel.TaxonomyAssignment(termId, position++));
        }
        return List.copyOf(assignments);
    }
}
