package com.eypasoft.euframe.content.application.port.out;

import java.time.LocalDate;

public interface ArticleViewPersistencePort {

    /**
     * 按 (viewer, 天) 去重并原子自增浏览数；本次是新浏览返回 true。
     * 文章不存在或当天已计均返回 false。
     */
    boolean recordViewIfNew(long articleId, String viewerKey, LocalDate day);

    /** 清理 cutoff 之前的去重标记，返回删除行数。 */
    int purgeViewMarksBefore(LocalDate day);

    /** 清理保留期外的每日聚合，单批最多五千行。 */
    int purgeDailyViewsBefore(LocalDate day);
}
