package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;

/** Public catalog query used by content pages and authoring clients. */
public interface GetContentTaxonomyUseCase {
    ContentTaxonomyView.Catalog getCatalog(ArticleType articleType, boolean activeOnly);
}
