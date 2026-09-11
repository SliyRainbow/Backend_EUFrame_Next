package com.eypasoft.euframe.content.application;

import com.eypasoft.euframe.content.application.port.in.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaxonomyCatalogService implements GetContentTaxonomyUseCase, ManageContentTaxonomyUseCase {
    private final TaxonomyCatalogPort catalog;

    public TaxonomyCatalogService(TaxonomyCatalogPort catalog) {
        this.catalog = catalog;
    }

    @Override
    @Transactional(readOnly = true)
    public ContentTaxonomyView.Catalog getCatalog(ArticleType articleType, boolean activeOnly) {
        return catalog.findCatalog(articleType, activeOnly);
    }

    @Override
    @Transactional
    public ContentTaxonomyView.Dimension createDimension(ArticleType articleType, DimensionCommand command) {
        requireType(articleType);
        return catalog.insertDimension(articleType, normalized(command));
    }

    @Override
    @Transactional
    public ContentTaxonomyView.Dimension updateDimension(long dimensionId, DimensionCommand command) {
        if (dimensionId <= 0) throw new IllegalArgumentException("dimensionId must be positive");
        return catalog.updateDimension(dimensionId, normalized(command));
    }

    @Override
    @Transactional
    public ContentTaxonomyView.Term createTerm(long dimensionId, TermCommand command) {
        if (dimensionId <= 0) throw new IllegalArgumentException("dimensionId must be positive");
        return catalog.insertTerm(dimensionId, normalized(command));
    }

    @Override
    @Transactional
    public ContentTaxonomyView.Term updateTerm(long termId, TermCommand command) {
        if (termId <= 0) throw new IllegalArgumentException("termId must be positive");
        return catalog.updateTerm(termId, normalized(command));
    }

    private static void requireType(ArticleType articleType) {
        if (articleType == null) throw new IllegalArgumentException("articleType is required");
    }

    private static DimensionCommand normalized(DimensionCommand command) {
        if (command == null) throw new IllegalArgumentException("dimension command is required");
        return new DimensionCommand(
                required(command.key(), "dimension key"),
                required(command.nameZh(), "Chinese name"),
                required(command.nameEn(), "English name"),
                optional(command.description()),
                command.selectionMode() == null ? ContentTaxonomyView.SelectionMode.MULTI : command.selectionMode(),
                command.active(),
                position(command.position())
        );
    }

    private static TermCommand normalized(TermCommand command) {
        if (command == null) throw new IllegalArgumentException("term command is required");
        return new TermCommand(
                required(command.key(), "term key"),
                required(command.nameZh(), "Chinese name"),
                required(command.nameEn(), "English name"),
                optional(command.description()), command.parentId(), command.active(), position(command.position())
        );
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        return value.trim();
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static int position(int value) {
        if (value < 0) throw new IllegalArgumentException("position must be non-negative");
        return value;
    }
}
