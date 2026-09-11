package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase.DimensionCommand;
import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase.TermCommand;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;

public interface TaxonomyCatalogPort {
    ContentTaxonomyView.Catalog findCatalog(ArticleType articleType, boolean activeOnly);
    ContentTaxonomyView.Dimension insertDimension(ArticleType articleType, DimensionCommand command);
    ContentTaxonomyView.Dimension updateDimension(long dimensionId, DimensionCommand command);
    ContentTaxonomyView.Term insertTerm(long dimensionId, TermCommand command);
    ContentTaxonomyView.Term updateTerm(long termId, TermCommand command);
}
