package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.util.List;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

/** Read-only projections of the operator-managed content taxonomy catalog. */
public final class ContentTaxonomyView {
    private ContentTaxonomyView() { }

    public record Catalog(List<Dimension> dimensions) {
        public Catalog {
            dimensions = List.copyOf(dimensions == null ? List.of() : dimensions);
        }
    }

    public record Dimension(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long id,
            ArticleType articleType,
            String key,
            String nameZh,
            String nameEn,
            String description,
            SelectionMode selectionMode,
            boolean active,
            int position,
            List<Term> terms
    ) {
        public Dimension {
            terms = List.copyOf(terms == null ? List.of() : terms);
        }
    }

    public record Term(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long id,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long dimensionId,
            String key,
            String nameZh,
            String nameEn,
            String description,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long parentId,
            boolean active,
            int position
    ) { }

    public enum SelectionMode { SINGLE, MULTI }
}
