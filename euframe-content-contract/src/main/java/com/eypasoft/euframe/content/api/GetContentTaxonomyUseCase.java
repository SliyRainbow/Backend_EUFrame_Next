package com.eypasoft.euframe.content.api;

import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;

/** Public catalog query used by content pages and authoring clients. */
public interface GetContentTaxonomyUseCase {
    ContentTaxonomyView.Catalog getCatalog(ArticleType articleType, boolean activeOnly);
}
