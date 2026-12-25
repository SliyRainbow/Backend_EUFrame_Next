package com.eypasoft.euframe.content.application.port.out;

import java.util.List;

/**
 * 读取一篇文章已关联的作品分类双语信息，供文章详情展示与编辑器回填。
 */
public interface ArticleTaxonomyReader {

    List<Assignment> assignmentsOf(long articleId);

    record Assignment(
            long termId,
            String termKey,
            String termNameZh,
            String termNameEn,
            int position
    ) { }
}
