package com.eypasoft.euframe.content.api;

import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;

/**
 * 管理后台作品分类目录写端口：在固定主分区（{@link ArticleType}）下维护两级子分类树。
 */
public interface ManageContentTaxonomyUseCase {

    ContentTaxonomyView.Term createTerm(ArticleType articleType, TermCommand command);

    ContentTaxonomyView.Term updateTerm(long termId, TermCommand command);

    void deleteTerm(long termId);

    record TermCommand(
            String key,
            String nameZh,
            String nameEn,
            String description,
            String icon,
            Long parentId,
            boolean active,
            int position
    ) {
        public TermCommand(
                String key,
                String nameZh,
                String nameEn,
                String description,
                Long parentId,
                boolean active,
                int position
        ) {
            this(key, nameZh, nameEn, description, null, parentId, active, position);
        }
    }
}
