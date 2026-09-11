package com.eypasoft.euframe.content.application.port.out;

import java.util.List;

/**
 * 读取一篇文章已关联的子分类（含维度与子分类的双语名），供文章详情展示与编辑回填。
 * 与目录管理（{@link TaxonomyCatalogPort}）分开：这里只按文章聚合，不涉及目录增改。
 */
public interface ArticleTaxonomyReader {

    List<Assignment> assignmentsOf(long articleId);

    record Assignment(
            long dimensionId,
            String dimensionKey,
            String dimensionNameZh,
            String dimensionNameEn,
            long termId,
            String termKey,
            String termNameZh,
            String termNameEn,
            int position
    ) { }
}
