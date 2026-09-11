package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;

/** Administrative boundary for changing taxonomy metadata. */
public interface ManageContentTaxonomyUseCase {
    ContentTaxonomyView.Dimension createDimension(ArticleType articleType, DimensionCommand command);

    ContentTaxonomyView.Dimension updateDimension(long dimensionId, DimensionCommand command);

    ContentTaxonomyView.Term createTerm(long dimensionId, TermCommand command);

    ContentTaxonomyView.Term updateTerm(long termId, TermCommand command);

    record DimensionCommand(
            String key,
            String nameZh,
            String nameEn,
            String description,
            ContentTaxonomyView.SelectionMode selectionMode,
            boolean active,
            int position
    ) { }

    record TermCommand(
            String key,
            String nameZh,
            String nameEn,
            String description,
            Long parentId,
            boolean active,
            int position
    ) { }
}
