package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
        Map<Long, ContentTaxonomyView.Dimension> dimensionByTerm = new HashMap<>();
        for (ContentTaxonomyView.Dimension dimension : catalog.dimensions()) {
            for (ContentTaxonomyView.Term term : dimension.terms()) {
                dimensionByTerm.put(term.id(), dimension);
            }
        }

        Set<Long> singleDimensionsUsed = new HashSet<>();
        List<ContentArticleWriteModel.TaxonomyAssignment> assignments = new ArrayList<>(distinct.size());
        int position = 0;
        for (Long termId : distinct) {
            ContentTaxonomyView.Dimension dimension = dimensionByTerm.get(termId);
            if (dimension == null) throw new BusinessException("所选子分类不属于该分区或已停用");
            if (dimension.selectionMode() == ContentTaxonomyView.SelectionMode.SINGLE
                    && !singleDimensionsUsed.add(dimension.id())) {
                throw new BusinessException("分类维度「" + dimension.nameZh() + "」只能选择一个子分类");
            }
            assignments.add(new ContentArticleWriteModel.TaxonomyAssignment(dimension.id(), termId, position++));
        }
        return List.copyOf(assignments);
    }
}
