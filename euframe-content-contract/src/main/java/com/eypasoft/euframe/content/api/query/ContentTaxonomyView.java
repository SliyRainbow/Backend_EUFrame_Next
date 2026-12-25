package com.eypasoft.euframe.content.api.query;

import com.eypasoft.euframe.content.api.model.ArticleType;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.util.List;

/**
 * 作品分类目录只读投影：按五大内容主分区（{@link ArticleType}）直接组织两级子分类树。
 */
public final class ContentTaxonomyView {
    private ContentTaxonomyView() { }

    public record Catalog(List<Term> terms) {
        public Catalog {
            terms = List.copyOf(terms == null ? List.of() : terms);
        }
    }

    public record Term(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            ArticleType articleType,
            String key,
            String nameZh,
            String nameEn,
            String description,
            String icon,
            @JsonSerialize(using = ToStringSerializer.class) Long parentId,
            boolean active,
            int position
    ) {
        public Term(
                long id,
                ArticleType articleType,
                String key,
                String nameZh,
                String nameEn,
                String description,
                Long parentId,
                boolean active,
                int position
        ) {
            this(id, articleType, key, nameZh, nameEn, description, null, parentId, active, position);
        }
    }
}
