package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.content.api.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;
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

    public ContentTaxonomyView.Term createTerm(ArticleType type, ManageContentTaxonomyUseCase.TermCommand command) {
        return management.createTerm(type, command);
    }

    public ContentTaxonomyView.Term updateTerm(long id, ManageContentTaxonomyUseCase.TermCommand command) {
        return management.updateTerm(id, command);
    }

    public void deleteTerm(long id) {
        management.deleteTerm(id);
    }
}
