package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase.TermCommand;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;

import java.util.Optional;

public interface TaxonomyCatalogPort {

    ContentTaxonomyView.Catalog findCatalog(ArticleType articleType, boolean activeOnly);

    Optional<ContentTaxonomyView.Term> findTerm(long termId);

    ContentTaxonomyView.Term insertTerm(ArticleType articleType, TermCommand command);

    ContentTaxonomyView.Term updateTerm(long termId, TermCommand command);

    void deleteTerm(long termId);

    boolean hasActiveChildren(long parentTermId);

    boolean hasAnyChildren(long parentTermId);

    boolean isReferencedByArticles(long termId);
}
