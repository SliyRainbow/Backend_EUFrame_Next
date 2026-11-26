package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ContentArticle;

import java.util.Optional;

public interface ContentArticleReader {
    /** 按 id 读，不看发布状态与可见范围：作者编辑自己的作品时用。 */
    Optional<ContentArticle> findById(long articleId);

    /** 内部已发布快照；返回值必须由 ContentAccessPolicy 判定读者权限后才能进入响应。 */
    Optional<ContentArticle> findPublishedSnapshot(long articleId);
}
