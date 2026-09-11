package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.content.application.port.in.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.stereotype.Service;

@Service
public class AdminContentTaxonomyService {
    private final GetContentTaxonomyUseCase catalog;
    private final ManageContentTaxonomyUseCase management;

    public AdminContentTaxonomyService(GetContentTaxonomyUseCase catalog, ManageContentTaxonomyUseCase management) {
        this.catalog = catalog;
        this.management = management;
    }

    public ContentTaxonomyView.Catalog catalog(ArticleType type) {
        return catalog.getCatalog(type, false);
    }

    public ContentTaxonomyView.Dimension create(ArticleType type, ManageContentTaxonomyUseCase.DimensionCommand command) {
        return management.createDimension(type, command);
    }

    public ContentTaxonomyView.Dimension updateDimension(long id, ManageContentTaxonomyUseCase.DimensionCommand command) {
        return management.updateDimension(id, command);
    }

    public ContentTaxonomyView.Term createTerm(long dimensionId, ManageContentTaxonomyUseCase.TermCommand command) {
        return management.createTerm(dimensionId, command);
    }

    public ContentTaxonomyView.Term updateTerm(long id, ManageContentTaxonomyUseCase.TermCommand command) {
        return management.updateTerm(id, command);
    }
}
